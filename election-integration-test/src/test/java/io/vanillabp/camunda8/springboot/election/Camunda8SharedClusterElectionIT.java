package io.vanillabp.camunda8.springboot.election;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.LinkedList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.vanillabp.camunda8.test.ClusterUnderTest;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.spi.process.WorkflowNotFoundException;

/**
 * Two <code>camunda8</code> adapter ids on ONE cluster are told apart by the scope they
 * deployed under. They are not told apart by the first entry of
 * <code>prioritized-adapters</code>.
 * <p>
 * The scenario is the migration which the adapter documents as supported. A workflow is
 * started while only <code>c8-plain</code> exists, and it waits for a message. Then the
 * application is restarted with a second adapter id <code>c8-prefix</code> in FIRST priority.
 * It deploys the same process under a prefixed id onto the same cluster. Correlating the
 * message must reach the workflow of the OLD deployment.
 * <p>
 * <b>What fails without the fix.</b> Both adapters find the instance. The search behind
 * <code>awarenessOfWorkflow</code> filtered only by the aggregate-ID variable, and the walk
 * stops at the first <code>ACTIVE</code>. The message is then published as
 * <code>election-app__ElectionMessage</code>. Nobody subscribes to that, and the cluster
 * buffers it until its time to live passes. Nothing fails. The workflow just never continues.
 * That is why the assertion here is a task which ran.
 * <p>
 * The tenant is not part of this test, on purpose. Two ids which differ in
 * <code>use-prefix</code> versus <code>none</code> live in the default tenant. They are told
 * apart by the process definition id alone, which needs no authenticated cluster. The tenant
 * is one more comparison in the same scope key, and unit tests cover it.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@Testcontainers(disabledWithoutDocker = true)
public class Camunda8SharedClusterElectionIT {

  /**
   * How often a wait of this class asks again. It is the interval its own wait loop had.
   */
  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  /**
   * The election probes search the cluster, so this cluster brings secondary storage. The
   * adapter refuses a cluster which answers no search while it deploys. That is true for one
   * adapter id as well as for two. {@code Camunda8UnsearchableClusterIT} proves it.
   */
  @Container
  static final GenericContainer<?> CAMUNDA = ClusterUnderTest.cluster();

  private ConfigurableApplicationContext application;

  private static String restAddress() {

    return "http://"
        + CAMUNDA.getHost()
        + ":"
        + CAMUNDA.getMappedPort(8080);

  }

  private static String grpcAddress() {

    return "http://"
        + CAMUNDA.getHost()
        + ":"
        + CAMUNDA.getMappedPort(26500);

  }

  /**
   * @param withPrefixAdapter Whether the second adapter id is configured, in first
   *          priority. The restart of the migration does that
   */
  private ConfigurableApplicationContext boot(
      final boolean withPrefixAdapter) {

    final var arguments = new LinkedList<String>();
    arguments.add("--spring.config.name=camunda8-election-it");
    // a delivery log of this class alone, which outlives the restart within the class. The
    // other class of this module boots against clusters of its own, and a start ends when it
    // meets a cluster other than the one the delivery log holds records of
    arguments.add("--spring.datasource.url=jdbc:h2:mem:shared-cluster-election-it;DB_CLOSE_DELAY=-1");
    arguments.add("--spring.main.web-application-type=none");
    arguments.add("--vanillabp.adapters.c8-plain.rest-address="
        + restAddress());
    arguments.add("--vanillabp.adapters.c8-plain.grpc-address="
        + grpcAddress());
    // the correlation follows the start closely. The exporter of a cluster which just started
    // needs longer than the production default before the workflow can be found
    arguments.add("--vanillabp.adapters.c8-plain.workflow-visibility-timeout=PT60S");
    if (withPrefixAdapter) {
      arguments.add("--vanillabp.adapters.c8-prefix.type=camunda8");
      arguments.add("--vanillabp.adapters.c8-prefix.job-lease=use");
      arguments.add("--vanillabp.adapters.c8-prefix.name-clash-avoidance=use-prefix");
      arguments.add("--vanillabp.adapters.c8-prefix.rest-address="
          + restAddress());
      arguments.add("--vanillabp.adapters.c8-prefix.grpc-address="
          + grpcAddress());
      arguments.add("--vanillabp.adapters.c8-prefix.workflow-visibility-timeout=PT60S");
      arguments.add(
          "--vanillabp.workflow-modules.election-app.adapters.c8-prefix.resources-location=classpath:it-election");
      // the new deployment takes over new workflows. So the election has to find the old
      // ones
      arguments.add("--vanillabp.prioritized-adapters[0]=c8-prefix");
      arguments.add("--vanillabp.prioritized-adapters[1]=c8-plain");
    }
    return new SpringApplicationBuilder(ElectionTestApplication.class)
        .run(arguments.toArray(new String[0]));

  }

  @AfterEach
  public void closeWhatIsLeft() {

    if ((application != null) && application.isActive()) {
      application.close();
    }
    ElectionWorkflowService.reset();

  }

  private <T> T bean(
      final Class<T> type) {

    return application.getBean(type);

  }

  @Test
  @DisplayName("A message reaches the workflow of the adapter which started it, not the one in first priority")
  public void theMessageReachesTheAdapterHoldingTheWorkflow(
      final CapturedOutput output) throws Exception {

    // the application as it was before the migration. One adapter, no prefixes
    ElectionWorkflowService.reset();
    application = boot(false);
    final var aggregateId = bean(TransactionTemplate.class)
        .execute(status -> bean(ElectionWorkflowService.class)
            .startWorkflow()
            .getId());
    assertNotNull(aggregateId, "the workflow was started by 'c8-plain'");
    // the workflow in Camunda 8 is started after the caller's commit. So the return from
    // startWorkflow says nothing about the cluster yet. Closing here would leave the start to
    // the restart, where the prefixed adapter is already deployed. The instance which the
    // election has to find would then be created seconds before the message asks for it.
    Await.until(
        () -> theClusterAnswered(output, "CreateProcessInstance of process 'ElectionProcess'", "c8-plain"),
        Duration.ofMinutes(1), ASK_EVERY,
        "the workflow to reach the cluster while only 'c8-plain' exists");
    application.close();

    // and after the migration. The same cluster, and a second adapter id which deploys the
    // same process under a prefixed id. It is first in the prioritized list
    application = boot(true);
    correlateUntilTheClusterKnowsTheWorkflow(aggregateId);

    assertTrue(
        ElectionWorkflowService.SERVED.await(2, TimeUnit.MINUTES),
        "the message reached the workflow started before the migration - without the scope check it is "
            + "published under the prefixed name into a cluster where nobody subscribes to it");

    // The latch and the line are two events, and nothing orders them. The latch counts down
    // in the job worker. The thread which published writes the line which names the
    // publishing adapter, after the cluster acknowledged the command. The cluster correlates
    // the message and creates the job in the same step which answers that command. So the job
    // can be on its way to the worker before the publishing thread reaches its log
    // statement. On an idle machine the line came 23 to 43 ms before the handler, over four
    // runs. The whole assertion relied on that head start. A pause of the JVM or a busy build
    // server uses it up. That is how this test failed once without anybody touching it: the
    // message had reached the workflow, but the line had not reached the buffer. So the test
    // waits for the line it judges by. If you delay that line on purpose, the test fails
    // without this wait and passes with it.
    Await.until(
        () -> theClusterAnswered(output, "PublishMessage", "c8-plain"),
        Duration.ofMinutes(1), ASK_EVERY,
        "the adapter holding the workflow to report that IT published the message - the one in first "
            + "priority publishing instead is what the scope check prevents");

    // only the output of the running test. A sentence which is absent is only absent for the
    // test which says so
    assertFalse(
        theClusterAnswered(output, "PublishMessage", "c8-prefix"),
        () -> "the adapter of the new deployment must not answer for a workflow of the old one: "
            + output.getAllOfThisTest());

  }

  /**
   * Whether the trail says that the cluster took a command of an adapter.
   */
  private static boolean theClusterAnswered(
      final CapturedOutput output,
      final String command,
      final String adapterId) {

    return output
        .getAllOfThisTest()
        .lines()
        .filter(line -> line.contains("BPMS_ANSWERED: "
            + command))
        .anyMatch(line -> line.contains("adapter=%s,".formatted(adapterId)));

  }


  /**
   * Correlates the message, and accepts that the read model which the election asks may lag
   * behind.
   * <p>
   * After the restart there is no hint which adapter started the workflow. So the walk gets
   * the honest "unknown" of an exporter which has not indexed the instance yet. The core has
   * nothing to wait for. VanillaBP documents this remaining gap, and says the answer is to
   * retry the business operation. That is what happens here. This test asks WHICH adapter
   * answers for the workflow, not how fast the query API catches up.
   *
   * @param aggregateId The aggregate whose workflow waits for the message
   */
  private void correlateUntilTheClusterKnowsTheWorkflow(
      final Long aggregateId) {

    final var lastRefusal = new AtomicReference<WorkflowNotFoundException>();
    Await.until(
        () -> {
          try {
            final var aggregate = bean(ElectionAggregateRepository.class)
                .findById(aggregateId)
                .orElseThrow();
            bean(TransactionTemplate.class)
                .executeWithoutResult(
                    status -> bean(ElectionWorkflowService.class).theMessageArrived(aggregate));
            return true;
          } catch (final WorkflowNotFoundException e) {
            lastRefusal.set(e);
            return false;
          }
        },
        Duration.ofMinutes(1),
        Duration.ofMillis(500),
        "the message to find the workflow of aggregate "
            + aggregateId,
        () -> "the last refusal: "
            + lastRefusal.get());

  }

}
