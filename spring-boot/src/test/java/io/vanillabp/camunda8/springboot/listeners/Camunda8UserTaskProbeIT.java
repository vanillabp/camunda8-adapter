package io.vanillabp.camunda8.springboot.listeners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import io.vanillabp.camunda8.client.Camunda8ClientFactoryRegistry;
import io.vanillabp.camunda8.client.Camunda8Errors;
import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.spi.service.TaskEvent;

/**
 * Three user tasks of one workflow. One of them is completed behind VanillaBP's back. The test
 * shows what the check of the other open tasks makes of the three.
 * <p>
 * Whoever holds a user task which the engine manages can complete it: a task list, a form, an
 * operator. VanillaBP hears nothing when that happens outside its own
 * {@code completeUserTask}. Its record of the task stays open. {@code probe-open-user-tasks}
 * closes it. It sends an empty {@code UpdateUserTask} for each user task of an instance which
 * is still running. The cluster answers {@code 404} for the task which is gone.
 * <p>
 * The three tasks differ in one thing only, and that is the whole point:
 * <ul>
 * <li>the PLAIN one has no listener. It is completed through the raw client, and it has to be
 * reported as <code>CANCELED</code> at the next wake-up;</li>
 * <li>the SERVED one has an <code>updating</code> listener which a method of this application
 * serves. It stays open while the plain one is reported. So every wake-up in between probes it
 * and fires that listener. The adapter recognises the job by its action and its empty change
 * list. It completes the job without running the method.
 * {@link UserTaskProbeDockerWorkflowService#UPDATES_THE_APPLICATION_SAW} stays at zero because
 * of that. At the end the task is completed and reported as gone. That shows the probes really
 * reached it;</li>
 * <li>the FOREIGN one has an <code>updating</code> listener of a job type which nothing here
 * subscribes to. No probe is sent for it at all. So it is completed through the raw client like
 * the plain one, and it is still NOT reported, because the adapter cannot tell.</li>
 * </ul>
 * The wake-up is the redelivery of the asynchronous task's job. This class sets its lock to
 * three seconds.
 * <p>
 * Every user task here is delivered through its <code>creating</code> listener job. The REST
 * gateway of the 8.10 alphas dropped the batch those jobs arrive in. Without the CREATED
 * notification there is no delivery record to probe. So this class was kept off the preview
 * line. {@code 8.10.0-rc1} hands out the job, and the class runs there again.
 * <p>
 * The class is skipped when Docker is unavailable
 * ({@code @Testcontainers(disabledWithoutDocker = true)}).
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@SpringBootTest(
    classes = ListenerTestApplication.class,
    properties = {
        "spring.config.name=camunda8-listeners-it",
        // the question this test is about, off everywhere else
        "vanillabp.adapters.c8.probe-open-user-tasks=true",
        // the job of the asynchronous task goes back to the cluster after three seconds.
        // That redelivery is the wake-up which runs the check
        "vanillabp.adapters.c8.async-task-lock-renewal=PT3S"
    })
public class Camunda8UserTaskProbeIT extends SpringBootTestOnTheSharedCluster {

  /**
   * How often a wait of this class asks again. It is the interval its own wait loop had.
   */
  private static final Duration ASK_EVERY = Duration.ofMillis(500);

  @Autowired
  private UserTaskProbeDockerWorkflowService workflowService;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Autowired
  private Camunda8ClientFactoryRegistry clientFactoryRegistry;

  @Test
  @DisplayName("A user task completed elsewhere is reported, and a task nobody may probe is not")
  public void aUserTaskCompletedElsewhereIsReported() throws Exception {

    UserTaskProbeDockerWorkflowService.UPDATES_THE_APPLICATION_SAW.set(0);
    UserTaskProbeDockerWorkflowService.TASK_IDS.clear();
    UserTaskProbeDockerWorkflowService.WHAT_HAPPENED.clear();
    final var aggregateId = transactionTemplate
        .execute(status -> workflowService.startWorkflow().getId());
    assertNotNull(aggregateId);

    Await.until(
        () -> (whatHappenedTo(aggregateId, "theServedUserTask") != null) && (whatHappenedTo(aggregateId,
            "thePlainUserTask") != null) && (whatHappenedTo(aggregateId,
                "theForeignUserTask") != null) && (whatHappenedTo(aggregateId, "keepTheWorkflowAwake") != null),
        Duration.ofSeconds(120), ASK_EVERY,
        "all three user tasks and the asynchronous task to be open at once");

    // completed through the raw client, as a task list does. VanillaBP's own 'canceling'
    // listener does not fire for a completion. So nothing tells the application
    completeThroughTheCluster(taskIdOf(aggregateId, "thePlainUserTask"));
    completeThroughTheCluster(taskIdOf(aggregateId, "theForeignUserTask"));

    Await.until(
        () -> TaskEvent.Event.CANCELED.name().equals(whatHappenedTo(aggregateId, "thePlainUserTask")),
        Duration.ofSeconds(120), ASK_EVERY,
        "the next wake-up to report the user task which is gone");

    assertEquals(
        TaskEvent.Event.CREATED.name(),
        whatHappenedTo(aggregateId, "theForeignUserTask"),
        "the task whose updating listener nobody here serves is never probed, so nothing is derived "
            + "about it - a probe there would have left it standing in UPDATING for fifteen seconds");
    assertEquals(
        TaskEvent.Event.CREATED.name(),
        whatHappenedTo(aggregateId, "theServedUserTask"),
        "and the task which is still open answers the probe with 204");
    assertEquals(
        0,
        UserTaskProbeDockerWorkflowService.UPDATES_THE_APPLICATION_SAW.get(),
        "the probe fires the modelled 'updating' listener, and the adapter closes that job by its "
            + "action and its empty change list - no application method runs because somebody asked "
            + "whether a task is still there");

    // the served task is completed LAST, and only now. Up to here it had to be alive. Only
    // then did every wake-up above probe it, fire its 'updating' listener and close that job.
    // A task which is never probed would leave the counter at zero just the same. So this
    // half shows that the probe really reached it
    completeThroughTheCluster(taskIdOf(aggregateId, "theServedUserTask"));
    Await.until(
        () -> TaskEvent.Event.CANCELED.name().equals(whatHappenedTo(aggregateId, "theServedUserTask")),
        Duration.ofSeconds(120), ASK_EVERY,
        "the user task whose updating listener this application serves to be reported as gone");
    assertEquals(
        0,
        UserTaskProbeDockerWorkflowService.UPDATES_THE_APPLICATION_SAW.get(),
        "and not one of all those probes ever reached the application's method");

  }

  private static String taskIdOf(
      final Long aggregateId,
      final String formReference) {

    return UserTaskProbeDockerWorkflowService.TASK_IDS.get(aggregateId
        + "/"
        + formReference);

  }

  private static String whatHappenedTo(
      final Long aggregateId,
      final String formReference) {

    return UserTaskProbeDockerWorkflowService.WHAT_HAPPENED.get(aggregateId
        + "/"
        + formReference);

  }

  /**
   * Completes a user task the way somebody outside VanillaBP does. It waits while the cluster
   * is busy with the task.
   * <p>
   * The probe this test switches on is an <code>UpdateUserTask</code>. A task under update
   * stays in state <code>UPDATING</code> until the update and its listener job are through.
   * Measured on 8.9.19: 60 to 145 milliseconds per probe of the served task. For that long the
   * cluster answers every command against the task with HTTP <code>409</code>. Most probes come
   * right after the instance starts. That is when this test sends its completions, and a run of
   * the pull request for story 419 was refused there.
   * <p>
   * The adapter waits out the same window wherever it sends such a command itself. See
   * {@code Camunda8CommandRetry#sendWhileTheUserTaskIsStillChanging}. A task list has no such
   * helper and gets the <code>409</code>. So the test, which plays the task list, waits here.
   */
  private void completeThroughTheCluster(
      final String userTaskKey) {

    assertNotNull(userTaskKey, "the user task has to be known before it can be completed elsewhere");
    final var lastRefusal = new AtomicReference<RuntimeException>();
    Await.until(
        () -> {
          try {
            clientFactoryRegistry
                .getFactory("c8")
                .getClient()
                .newCompleteUserTaskCommand(Long.parseLong(userTaskKey))
                .send()
                .join();
            return true;
          } catch (final RuntimeException e) {
            if (!Camunda8Errors.refusedAboutAUserTaskItHolds(e)) {
              throw e;
            }
            lastRefusal.set(e);
            return false;
          }
        },
        Duration.ofSeconds(10),
        "the cluster to take the completion of user task "
            + userTaskKey,
        () -> "the last refusal: "
            + lastRefusal.get());

  }

}
