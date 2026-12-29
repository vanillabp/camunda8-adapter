package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import io.vanillabp.camunda8.client.Camunda8ClientFactoryRegistry;
import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * <code>max-jobs-active: 1</code> for one task, against a real cluster. Three jobs of that task
 * are waiting, but only one of them is in its handler. Meanwhile the adapter has free execution
 * slots, and another task is served. {@code Camunda8KeepsAskingWhileAHandlerRunsIT} is the
 * counterpart: without the key the same worker takes a second job while the first one runs.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@SpringBootTest(
    classes = DockerTestApplication.class,
    properties = "spring.config.name=camunda8-it")
public class Camunda8OneJobAtATimePerTaskIT extends SpringBootTestOnTheSharedCluster {

  private static final String WORKER_ID = "workerId";

  /**
   * How long the handler may stay inside. The test lets it out itself, so this is only the
   * upper limit. It is below the lock of two minutes.
   */
  private static final long BLOCK_MILLIS = 90_000;

  /**
   * How long the test looks for a second job of the slow task. The worker polls every 100
   * milliseconds, so a worker which could take a second job would have it long before.
   */
  private static final long LOOKING_FOR_A_SECOND_JOB = 6_000;

  @DynamicPropertySource
  static void camunda8Properties(
      final DynamicPropertyRegistry registry) {

    System.setProperty(WORKER_ID, "instance-under-test");
    registry.add(
        "vanillabp.workflow-modules.test-app.workflows.BlockingProcess.tasks.blockingTask.adapters.c8.max-jobs-active",
        () -> "1");
    registry.add("vanillabp.workflow-modules.test-app.adapters.c8.job-timeout", () -> "PT2M");

  }

  @AfterAll
  static void takeTheWorkerIdOutAgain() {

    System.clearProperty(WORKER_ID);

  }

  @Autowired
  private WorkerThreadsDockerWorkflowService blockingWorkflowService;

  @Autowired
  private QuickDockerWorkflowService quickWorkflowService;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Autowired
  private Camunda8ClientFactoryRegistry clientFactoryRegistry;

  @BeforeEach
  public void blockUntilTheTestIsDone() {

    WorkerThreadsDockerWorkflowService.reset();
    WorkerThreadsDockerWorkflowService.blockFor(BLOCK_MILLIS);

  }

  @AfterEach
  public void resetObservationsForWhoeverComesNext() {

    WorkerThreadsDockerWorkflowService.reset();

  }

  @Test
  @DisplayName("one job of the slow task runs at a time, while another task is served")
  public void oneJobOfTheSlowTaskAtATime() throws Exception {

    for (var i = 0; i < 3; ++i) {
      transactionTemplate.execute(status -> blockingWorkflowService.startBlocking().getId());
    }
    assertTrue(
        WorkerThreadsDockerWorkflowService.BLOCKING_ENTERED.await(30, TimeUnit.SECONDS),
        "the first job of the slow task is in its handler");

    transactionTemplate.execute(status -> quickWorkflowService.startWorkflow().getId());
    assertTrue(
        WorkerThreadsDockerWorkflowService.QUICK_SERVED.await(30, TimeUnit.SECONDS),
        "the other task is served");
    assertTrue(
        WorkerThreadsDockerWorkflowService.QUICK_SERVED_WHILE_BLOCKED.get(),
        "and it did not wait for the slow one");

    assertEquals(
        false,
        WorkerThreadsDockerWorkflowService.BLOCKING_TASK_SERVED_AGAIN_WHILE_BLOCKED
            .await(LOOKING_FOR_A_SECOND_JOB, TimeUnit.MILLISECONDS),
        "no second job of the slow task reached its handler");
    assertTrue(WorkerThreadsDockerWorkflowService.isBlocking(), "and the first one was still inside");

    WorkerThreadsDockerWorkflowService.RELEASE_THE_SLOT.countDown();

    // Operate reads the same field from the same index. The cluster is shared, and a search
    // answers its first page only, with the oldest jobs first. So the search asks for this worker
    final var client = clientFactoryRegistry.getFactory("c8").getClient();
    final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    var servedByThisInstance = 0L;
    while ((servedByThisInstance < 3) && (System.nanoTime() < deadline)) {
      servedByThisInstance = client
          .newJobSearchRequest()
          .filter(filter -> filter.worker("instance-under-test"))
          .send()
          .join()
          .items()
          .stream()
          .filter(job -> job.getType().endsWith("blockingTask"))
          .count();
      Thread.sleep(500);
    }
    assertEquals(3, servedByThisInstance, "all three were served in the end, under the worker id of this instance");

  }

}
