package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import io.vanillabp.camunda8.client.Camunda8ClientFactoryRegistry;
import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.camunda8.wiring.Camunda8CancelListeners;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.spi.service.WorkflowEnd;

/**
 * An instance canceled through the API, against a real cluster.
 * <p>
 * This test measures a claim which the unit tests can only pin down halfway. They hold what
 * the adapter writes into a model and what it makes of a job. Only a cluster of the line
 * really runs the listener when somebody terminates an instance. The two are worth telling
 * apart. Otherwise a line which stopped running the listener would show up as a workflow
 * which is canceled without a word, and nothing here would turn red.
 * <p>
 * It runs on the 8.10 line and nowhere else. The <code>cancel</code> execution listener of
 * the process element arrived there. On the older lines the class is skipped and does not
 * fail, so their run costs no container for it. That line is GA, so every pull request runs
 * this class.
 * <p>
 * The instance waits at a service task in one case and at a Camunda-managed user task in the
 * other. The second case runs through two listener jobs. The cluster first hands out the job
 * of the <code>canceling</code> listener of the task, and it ends the element only after the
 * adapter answered it. Only then, with every child element terminated, does the
 * <code>cancel</code> listener of the process fire. {@link Camunda8CancelListeners} holds what
 * the adapter answers there. On 8.10.0-alpha5 that path was broken: the job of the
 * <code>canceling</code> listener was created and never handed out, so the instance stayed
 * ACTIVE. That is camunda/camunda#58193, fixed from 8.10.0-rc1 on.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@EnabledIf("theLineReportsACancelation")
@SpringBootTest(
    classes = DockerTestApplication.class,
    properties = "spring.config.name=camunda8-it")
public class Camunda8WorkflowCanceledIT extends SpringBootTestOnTheSharedCluster {

  /**
   * How often a wait of this class asks again. It is the interval its own wait loop had.
   */
  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  /**
   * Whether the release line of this build reports the cancelation of an instance at all. It
   * is read before the container of this class starts. So a line without the construct pays
   * nothing for a test which could not pass.
   *
   * @return Whether to run this class
   */
  static boolean theLineReportsACancelation() {

    return Camunda8CancelListeners.theProcessCanReportItsCancellation();

  }

  @Autowired
  private CanceledDockerWorkflowService workflowService;

  @Autowired
  private CanceledDockerAggregateRepository repository;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Autowired
  private Camunda8ClientFactoryRegistry clientFactoryRegistry;

  @Test
  @DisplayName("An instance canceled through the API reports its end as CANCELED")
  public void aCanceledInstanceReportsItsEnd() throws Exception {

    final var aggregateId = transactionTemplate
        .execute(status -> workflowService.startWorkflow(new CanceledDockerAggregate()).getId());
    CanceledDockerWorkflowService.ENDED_AS.remove(String.valueOf(aggregateId));

    Await.until(
        () -> openTaskOf(aggregateId) != null,
        Duration.ofSeconds(60), ASK_EVERY,
        "the instance to reach its asynchronous task");

    cancel(theInstanceOf(aggregateId));

    assertTheEndIsReportedAsCanceled(aggregateId);

  }

  @Test
  @DisplayName("An instance canceled at a Camunda user task reports its end as CANCELED")
  public void anInstanceCanceledAtAUserTaskReportsItsEnd() throws Exception {

    final var aggregateId = transactionTemplate
        .execute(status -> {
          final var aggregate = new CanceledDockerAggregate();
          aggregate.setUserTaskWanted(true);
          return workflowService.startWorkflow(aggregate).getId();
        });
    CanceledDockerWorkflowService.ENDED_AS.remove(String.valueOf(aggregateId));

    Await.until(
        () -> userTaskOf(aggregateId) != null,
        Duration.ofSeconds(60), ASK_EVERY,
        "the instance to reach its Camunda user task");

    cancel(theInstanceOfTheUserTask(aggregateId));

    assertTheEndIsReportedAsCanceled(aggregateId);

  }

  private void cancel(
      final long instanceKey) {

    clientFactoryRegistry
        .getFactory("c8")
        .getClient()
        .newCancelInstanceCommand(instanceKey)
        .send()
        .join();

  }

  private void assertTheEndIsReportedAsCanceled(
      final Long aggregateId) throws Exception {

    // the aggregate and not the map. The handler fills both. But the map is written inside
    // the transaction of the delivery, so it is visible before that transaction committed.
    // At that moment a reader of the database would still see the aggregate as it was
    Await.until(
        () -> endedAsOf(aggregateId) != null,
        Duration.ofSeconds(60), ASK_EVERY,
        "the application to have stored the end of the workflow");

    assertEquals(
        WorkflowEnd.Kind.CANCELED.name(),
        CanceledDockerWorkflowService.ENDED_AS.get(String.valueOf(aggregateId)),
        "a cancelation is reported as one, not as a completion");
    assertEquals(
        WorkflowEnd.Kind.CANCELED.name(),
        endedAsOf(aggregateId),
        "and the handler ran in a transaction of the application, so the aggregate holds it too");

  }

  /**
   * How the workflow of that aggregate ended, as the aggregate itself holds it. Or
   * <code>null</code> while the transaction of the delivery has not committed yet.
   */
  private String endedAsOf(
      final Long aggregateId) {

    return transactionTemplate
        .execute(status -> repository.findById(aggregateId).map(CanceledDockerAggregate::getEndedAs).orElse(null));

  }

  /**
   * The job key which the asynchronous task handler wrote, or <code>null</code> while the
   * instance has not reached the task yet.
   */
  private String openTaskOf(
      final Long aggregateId) {

    return transactionTemplate
        .execute(status -> repository.findById(aggregateId).map(CanceledDockerAggregate::getOpenTaskId).orElse(null));

  }

  /**
   * The key of the Camunda user task which the user task method wrote, or <code>null</code>
   * while the instance has not reached the user task yet.
   */
  private String userTaskOf(
      final Long aggregateId) {

    return transactionTemplate
        .execute(status -> repository.findById(aggregateId).map(CanceledDockerAggregate::getUserTaskId).orElse(null));

  }

  /**
   * The process instance key of the workflow of that aggregate, read from its Camunda user
   * task. The search is fed asynchronously, as for the job below.
   */
  private long theInstanceOfTheUserTask(
      final Long aggregateId) throws Exception {

    final var instanceKey = new AtomicLong(0L);
    Await.until(
        () -> {
          final var userTasks = clientFactoryRegistry
              .getFactory("c8")
              .getClient()
              .newUserTaskSearchRequest()
              .filter(filter -> filter.userTaskKey(Long.parseLong(userTaskOf(aggregateId))))
              .send()
              .join()
              .items();
          if (userTasks.isEmpty()) {
            return Boolean.FALSE;
          }
          instanceKey.set(userTasks.getFirst().getProcessInstanceKey());
          return Boolean.TRUE;
        },
        Duration.ofSeconds(60), ASK_EVERY,
        "the search to report the user task the instance waits at");
    return instanceKey.get();

  }

  /**
   * The process instance key of the workflow of that aggregate. It is read from the job which
   * the application holds open.
   * <p>
   * The read goes through the search, and an exporter feeds the search asynchronously. So
   * the method waits for the job to turn up and does not read only once.
   */
  private long theInstanceOf(
      final Long aggregateId) throws Exception {

    final var instanceKey = new AtomicLong(0L);
    Await.until(
        () -> {
          final var jobs = clientFactoryRegistry
              .getFactory("c8")
              .getClient()
              .newJobSearchRequest()
              .filter(filter -> filter.jobKey(Long.parseLong(openTaskOf(aggregateId))))
              .send()
              .join()
              .items();
          if (jobs.isEmpty()) {
            return Boolean.FALSE;
          }
          instanceKey.set(jobs.getFirst().getProcessInstanceKey());
          return Boolean.TRUE;
        },
        Duration.ofSeconds(60), ASK_EVERY,
        "the search to report the job the application holds open");
    return instanceKey.get();

  }

}
