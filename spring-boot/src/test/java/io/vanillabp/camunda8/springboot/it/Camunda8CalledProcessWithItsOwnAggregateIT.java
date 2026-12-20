package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.vanillabp.camunda8.client.Camunda8ClientFactoryRegistry;
import io.vanillabp.camunda8.test.ClusterUnderTest;
import io.vanillabp.camunda8.wiring.Camunda8CancelListeners;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.integration.test.utils.delivery.TaskDeliveryLogReader;
import io.vanillabp.integration.test.utils.delivery.TaskDeliveryLogReader.Delivery;
import io.vanillabp.spi.service.WorkflowEnd;

/**
 * A call activity which calls a process that is the <code>bpmnProcess</code> of a workflow
 * service of its own, with an aggregate of its own, against a real cluster.
 * <p>
 * The platform says such a process is no called process in the sense of VanillaBP. A called
 * process runs on the aggregate of its caller, and its start and its end stay inside the
 * caller's workflow. This one is a workflow of its own. Its
 * <code>&#64;WorkflowStartedByBpms</code> method builds a new aggregate, its
 * <code>&#64;WorkflowEnded</code> method runs at its own end, and its delivery records are
 * released at its own end. That is decision 124 of the platform, and this class holds it on
 * Camunda 8.
 * <p>
 * The call activity of the caller passes no variable in either direction. Both aggregates
 * name their id attribute <code>id</code>, and with the default mapping of the cluster that
 * name breaks both ends of the call today:
 * <ul>
 * <li>Handed down, the caller's id makes the core refuse the start of the called process. It
 * reads the variable as the name of an existing workflow, finds no aggregate of the called
 * class with that id, and the start job ends in an incident.</li>
 * <li>Handed back up at the end of the called process, the id of the called workflow replaces
 * the caller's. The next task of the caller names an aggregate the caller does not have, and
 * it ends in an incident as well.</li>
 * </ul>
 * So this class does not cover a call activity with the default mapping.
 * <p>
 * The test switches on <code>vanillabp.delivery.release-on-workflow-end</code>. Without it
 * the records wait for the retention, and nothing would tell the end of the called workflow
 * from the end of the caller.
 * <p>
 * This class has a cluster of its own. The other tests of this module share one. The setting
 * above changes what the adapter deploys. It counts for the whole workflow module, so the
 * adapter adds the listener which reports the end of a workflow to EVERY process of
 * <code>test-app</code>, not only to the two of this class. The cluster takes such a model as a
 * new version. On the shared cluster this class therefore deployed a new version of every
 * process, and the next class deployed one more, without the listener. A process whose methods
 * name a version, like <code>VersionedProcess</code>, then got a version no method serves. The
 * start of the application refuses that, so this class and every class after it failed to
 * start. A cluster of its own keeps the models of the shared cluster the same in any order of
 * the classes.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = DockerTestApplication.class,
    properties = {
        "spring.config.name=camunda8-it", "vanillabp.delivery.release-on-workflow-end=true"
    })
// closed when the class is done. This context has a cluster of its own. Spring would keep
// the context until the JVM exits. And a context which outlives its cluster keeps its job
// workers polling an address nobody answers
@DirtiesContext
public class Camunda8CalledProcessWithItsOwnAggregateIT {

  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(60);

  private static final String WORKFLOW_MODULE = "test-app";

  private static final String CALLER_PROCESS = "OwnAggregateCallerProcess";

  private static final String CALLED_PROCESS = "OwnAggregateCalledProcess";

  @Container
  static final GenericContainer<?> CAMUNDA = ClusterUnderTest.cluster("release-on-workflow-end");

  @DynamicPropertySource
  static void theAddressesOfTheClusterOfThisClass(
      final DynamicPropertyRegistry registry) {

    registry.add("vanillabp.adapters.c8.rest-address", () -> ClusterUnderTest.restAddress(CAMUNDA));
    registry.add("vanillabp.adapters.c8.grpc-address", () -> ClusterUnderTest.grpcAddress(CAMUNDA));

  }

  /**
   * Whether the release line of this build reports the cancelation of an instance. Only
   * then can a canceled caller tell the called workflow that it ended.
   *
   * @return Whether to run the test of the cancelation
   */
  static boolean theLineReportsACancelation() {

    return Camunda8CancelListeners.theProcessCanReportItsCancellation();

  }

  @Autowired
  private OwnAggregateCallerDockerWorkflowService callerService;

  @Autowired
  private OwnAggregateCalledDockerWorkflowService calledService;

  @Autowired
  private OwnAggregateCallerDockerAggregateRepository callers;

  @Autowired
  private OwnAggregateCalledDockerAggregateRepository calledOnes;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Autowired
  private DataSource dataSource;

  @Autowired
  private Camunda8ClientFactoryRegistry clientFactoryRegistry;

  @BeforeEach
  void nothingIsCountedYet() {

    OwnAggregateCalledDockerWorkflowService.STARTS.set(0);

  }

  @Test
  @DisplayName("A called process with an aggregate of its own is a workflow of its own")
  public void theCalledProcessIsAWorkflowOfItsOwn() throws Exception {

    final var callerId = startTheCaller();
    final var calledId = theCalledWorkflowOf(callerId);

    // 1. a NEW aggregate, which the start method of the called workflow built
    assertEquals(1, OwnAggregateCalledDockerWorkflowService.STARTS.get(),
        "the application was asked once to build the aggregate of the called workflow");
    assertNotEquals(callerId, calledId, "the called workflow has an aggregate of its own");
    assertTrue(calledId.startsWith("called-"),
        "the id is the one the start method chose: "
            + calledId);
    assertTrue(
        deliveriesOf(calledId).stream().anyMatch(delivery -> "awaitInTheCalled".equals(delivery.taskDefinition())),
        "the task of the called process is delivered for the new aggregate: "
            + deliveriesOf(calledId));

    transactionTemplate.executeWithoutResult(status -> calledService.completeTheOpenTask(calledId));

    // 2. and 4. the called workflow ends on its own, and its records go with it, while the
    // caller still runs
    awaitTheEnd(calledId, this::calledEndedAs, WorkflowEnd.Kind.COMPLETED);
    assertEquals(List.of(WorkflowEnd.Kind.COMPLETED.name()), OwnAggregateCalledDockerWorkflowService.ENDS.get(calledId),
        "the called workflow reports its end once");
    assertEquals(List.of(), deliveriesOf(calledId),
        "the records of the called workflow are released at its own end");
    assertEquals(null, OwnAggregateCallerDockerWorkflowService.ENDS.get(callerId),
        "the caller has not ended with the called workflow");

    // the caller goes on with its own aggregate, and its task is delivered under its own id
    Await.until(() -> openTaskOfTheCaller(callerId) != null, WAIT_AT_MOST, ASK_EVERY,
        "the caller to reach its own task after the call");
    assertTrue(
        deliveriesOf(callerId).stream().anyMatch(delivery -> "awaitInTheCaller".equals(delivery.taskDefinition())),
        "the caller's task is delivered for the caller's aggregate: "
            + deliveriesOf(callerId));

    transactionTemplate.executeWithoutResult(status -> callerService.completeTheOpenTask(callerId));

    awaitTheEnd(callerId, this::callerEndedAs, WorkflowEnd.Kind.COMPLETED);
    assertEquals(List.of(WorkflowEnd.Kind.COMPLETED.name()), OwnAggregateCallerDockerWorkflowService.ENDS.get(callerId),
        "the caller reports its own end once");
    assertEquals(List.of(WorkflowEnd.Kind.COMPLETED.name()), OwnAggregateCalledDockerWorkflowService.ENDS.get(calledId),
        "the end of the caller is not reported to the called workflow again");
    assertEquals(List.of(), deliveriesOf(callerId), "the caller's records are released at its end");

    // 2. one start row each, under the process each workflow was started with
    assertOneStartRow(callerId, CALLER_PROCESS);
    assertOneStartRow(calledId, CALLED_PROCESS);

  }

  @Test
  @EnabledIf("theLineReportsACancelation")
  @DisplayName("A canceled caller cancels the called workflow, which reports its own end")
  public void aCanceledCallerCancelsTheCalledWorkflow() throws Exception {

    final var callerId = startTheCaller();
    final var calledId = theCalledWorkflowOf(callerId);

    cancel(theCallerInstanceOf(calledId));

    // 3. the cluster terminates the called instance with its caller. Each reports its end
    awaitTheEnd(calledId, this::calledEndedAs, WorkflowEnd.Kind.CANCELED);
    awaitTheEnd(callerId, this::callerEndedAs, WorkflowEnd.Kind.CANCELED);
    assertEquals(List.of(WorkflowEnd.Kind.CANCELED.name()), OwnAggregateCalledDockerWorkflowService.ENDS.get(calledId),
        "the called workflow reports its cancelation once");
    assertEquals(List.of(WorkflowEnd.Kind.CANCELED.name()), OwnAggregateCallerDockerWorkflowService.ENDS.get(callerId),
        "the caller reports its cancelation once");

    // 4. the records of the called workflow went with its own end
    assertEquals(List.of(), deliveriesOf(calledId),
        "the records of the called workflow are released at its own end");

  }

  private String startTheCaller() {

    final var callerId = "caller-"
        + UUID.randomUUID();
    transactionTemplate.executeWithoutResult(status -> {
      final var aggregate = new OwnAggregateCallerDockerAggregate();
      aggregate.setId(callerId);
      callerService.startWorkflow(aggregate);
    });
    return callerId;

  }

  /**
   * The id of the aggregate which the start of the called process built. The class starts
   * one caller at a time, so it is the one aggregate of the called process whose task is
   * open and which has not ended.
   */
  private String theCalledWorkflowOf(
      final String callerId) throws Exception {

    Await.until(
        () -> !runningCalledWorkflows().isEmpty(),
        WAIT_AT_MOST, ASK_EVERY,
        "the called process of caller '"
            + callerId
            + "' to reach its task");
    final var running = runningCalledWorkflows();
    assertEquals(1, running.size(), "one call, one called workflow: "
        + running);
    return running.getFirst();

  }

  private List<String> runningCalledWorkflows() {

    return transactionTemplate
        .execute(status -> calledOnes
            .findAll()
            .stream()
            .filter(aggregate -> aggregate.getOpenTaskId() != null)
            .filter(aggregate -> aggregate.getEndedAs() == null)
            .map(OwnAggregateCalledDockerAggregate::getId)
            .toList());

  }

  private void awaitTheEnd(
      final String aggregateId,
      final Function<String, String> endedAs,
      final WorkflowEnd.Kind kind) throws Exception {

    Await.until(
        () -> endedAs.apply(aggregateId) != null,
        WAIT_AT_MOST, ASK_EVERY,
        "the end of the workflow of aggregate '"
            + aggregateId
            + "' to be stored");
    assertEquals(kind.name(), endedAs.apply(aggregateId),
        "how the workflow of aggregate '"
            + aggregateId
            + "' ended");

  }

  private String calledEndedAs(
      final String aggregateId) {

    return transactionTemplate
        .execute(
            status -> calledOnes.findById(aggregateId).map(OwnAggregateCalledDockerAggregate::getEndedAs).orElse(null));

  }

  private String callerEndedAs(
      final String aggregateId) {

    return transactionTemplate
        .execute(
            status -> callers.findById(aggregateId).map(OwnAggregateCallerDockerAggregate::getEndedAs).orElse(null));

  }

  private String openTaskOfTheCaller(
      final String aggregateId) {

    return transactionTemplate
        .execute(
            status -> callers.findById(aggregateId).map(OwnAggregateCallerDockerAggregate::getOpenTaskId).orElse(null));

  }

  private List<Delivery> deliveriesOf(
      final String aggregateId) {

    return TaskDeliveryLogReader
        .of(dataSource)
        .deliveries()
        .stream()
        .filter(delivery -> aggregateId.equals(delivery.aggregateId()))
        .toList();

  }

  private void assertOneStartRow(
      final String aggregateId,
      final String bpmnProcessId) {

    final var starts = TaskDeliveryLogReader
        .of(dataSource)
        .workflowStartsOfAggregate(aggregateId);
    assertEquals(1, starts.size(), "one start row for the workflow of '"
        + aggregateId
        + "': "
        + starts);
    assertEquals(WORKFLOW_MODULE, starts.getFirst().workflowModuleId());
    assertEquals(bpmnProcessId, starts.getFirst().bpmnProcessId(),
        "the start row names the process the workflow was started with");

  }

  /**
   * The process instance key of the caller, read from the instance of the called process.
   * That one is found through the job its task holds open. Both reads go through the search,
   * which an exporter feeds asynchronously, so they wait.
   */
  private long theCallerInstanceOf(
      final String calledId) throws Exception {

    final var jobKey = Long.parseLong(transactionTemplate
        .execute(status -> calledOnes.findById(calledId).orElseThrow().getOpenTaskId()));
    final var callerKey = new AtomicLong(0L);
    Await.until(
        () -> {
          final var client = clientFactoryRegistry.getFactory("c8").getClient();
          final var jobs = client
              .newJobSearchRequest()
              .filter(filter -> filter.jobKey(jobKey))
              .send()
              .join()
              .items();
          if (jobs.isEmpty()) {
            return Boolean.FALSE;
          }
          final var parent = client
              .newProcessInstanceGetRequest(jobs.getFirst().getProcessInstanceKey())
              .send()
              .join()
              .getParentProcessInstanceKey();
          if (parent == null) {
            return Boolean.FALSE;
          }
          callerKey.set(parent);
          return Boolean.TRUE;
        },
        WAIT_AT_MOST, ASK_EVERY,
        "the search to report the instance which called the called process");
    return callerKey.get();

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

}
