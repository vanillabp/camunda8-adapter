package io.vanillabp.camunda8.springboot.messageevents;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.camunda8.springboot.messageevents.MessageEventsAggregate.Scenario;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * {@code @WorkflowTask} methods at message throw events and message end events, against a real
 * cluster. VanillaBP 1 served both. Whatever a method can do at a service task it can do here:
 * run through, complete later, raise a BPMN error, hear that it was canceled, read the round
 * of a multi-instance and be tried again.
 * <p>
 * The model runs with {@code use-prefix}. So every case also shows that the worker and the
 * model agree on the prefixed job type.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@SpringBootTest(
    classes = MessageEventsTestApplication.class,
    properties = "spring.config.name=camunda8-message-events-it")
public class Camunda8MessageEventTasksIT extends SpringBootTestOnTheSharedCluster {

  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(120);

  @Autowired
  private MessageEventsWorkflowService workflowService;

  @Autowired
  private MessageEventsAggregateRepository repository;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Test
  @DisplayName("A throw event and an end event run their methods, and the workflow ends")
  public void bothEventsRunTheirMethods() {

    final var aggregateId = start(Scenario.NOTIFY);

    awaitWhatRan(aggregateId, "notifyCustomer,confirmOrder,ended");

  }

  @Test
  @DisplayName("Events inside a multi-instance subprocess are handed item, index and total")
  public void theEventsReadTheRoundOfTheSubprocessAroundThem() {

    final var aggregateId = start(Scenario.LOOP);

    awaitWhatRan(aggregateId, "notify a#0/2,confirm a#0/2,notify b#1/2,confirm b#1/2,ended");

  }

  @Test
  @DisplayName("A TaskException at a throw event reaches the error boundary event around it")
  public void aThrowEventRaisesABpmnError() {

    final var aggregateId = start(Scenario.REFUSED_AT_THROW);

    awaitWhatRan(aggregateId, "reserveGoods,handleRefusal,ended");

  }

  @Test
  @DisplayName("A TaskException at an end event reaches the error boundary event around it")
  public void anEndEventRaisesABpmnError() {

    final var aggregateId = start(Scenario.REFUSED_AT_END);

    awaitWhatRan(aggregateId, "reserveGoods,deliverGoods,handleRefusal,ended");

  }

  @Test
  @DisplayName("Both events wait for completeTask where the method takes a @TaskId")
  public void bothEventsAreCompletedLater() {

    final var aggregateId = start(Scenario.LATER);

    awaitWhatRan(aggregateId, "askSupplier CREATED");
    inATransaction(aggregateId, workflowService::complete);
    awaitWhatRanBesidesALateCancelationOf(aggregateId, "askSupplier CREATED,awaitReceipt CREATED", "askSupplier");
    inATransaction(aggregateId, workflowService::complete);
    awaitWhatRanBesidesALateCancelationOf(
        aggregateId,
        "askSupplier CREATED,awaitReceipt CREATED,ended",
        "askSupplier",
        "awaitReceipt");

  }

  @Test
  @DisplayName("cancelTask raises a BPMN error at an event which waits")
  public void anEventWhichWaitsIsRefusedLater() {

    final var aggregateId = start(Scenario.LATER);

    awaitWhatRan(aggregateId, "askSupplier CREATED");
    inATransaction(aggregateId, workflowService::refuse);
    awaitWhatRanBesidesALateCancelationOf(aggregateId, "askSupplier CREATED,handleRefusal,ended", "askSupplier");

  }

  @Test
  @DisplayName("An event the workflow leaves while it waits is reported as CANCELED")
  public void anEventWhichWaitsIsCanceled() {

    final var throwEvent = start(Scenario.LATER);
    awaitWhatRan(throwEvent, "askSupplier CREATED");
    inATransaction(throwEvent, workflowService::takeOverFromOutside);
    awaitAmongWhatRan(throwEvent, "askSupplier CANCELED");

    final var endEvent = start(Scenario.LATER);
    awaitWhatRan(endEvent, "askSupplier CREATED");
    inATransaction(endEvent, workflowService::complete);
    awaitWhatRanBesidesALateCancelationOf(endEvent, "askSupplier CREATED,awaitReceipt CREATED", "askSupplier");
    inATransaction(endEvent, workflowService::takeOverFromOutside);
    awaitAmongWhatRan(endEvent, "awaitReceipt CANCELED");

  }

  @Test
  @DisplayName("An event with modelled retries is tried again after a failure")
  public void anEventIsTriedAgain() {

    final var aggregateId = start(Scenario.RETRIED);

    awaitWhatRan(aggregateId, "notifyWarehouse,ended");
    assertEquals(
        2,
        MessageEventsWorkflowService.DELIVERIES_TO_THE_WAREHOUSE.get(aggregateId).get(),
        "the first delivery failed, and the retry the model names delivered the event again");

  }

  private Long start(
      final Scenario scenario) {

    return transactionTemplate
        .execute(status -> workflowService.startWorkflow(scenario).getId());

  }

  private void inATransaction(
      final Long aggregateId,
      final Consumer<MessageEventsAggregate> action) {

    transactionTemplate
        .executeWithoutResult(status -> action.accept(repository.findById(aggregateId).orElseThrow()));

  }

  private void awaitWhatRan(
      final Long aggregateId,
      final String expected) {

    awaitWhatRan(aggregateId, expected, expected::equals);

  }

  /**
   * Waits for what ran, but leaves out a CANCELED of a task which this test closed itself.
   * <p>
   * The application closes such a task in two steps. The adapter sends the command to the
   * cluster, and only then does the core mark the record of the task as closed. The cluster may
   * move on in between: it ends the workflow or hands out the next job. Both make the core look
   * for tasks the cluster no longer has, and the record of the closed task still reads open. So
   * the core may report that task as CANCELED, too. The core accepts this on purpose: a task
   * reported as canceled once too often does less harm than a task the application never hears
   * about. A test which closes a task therefore must not fail on that one extra entry.
   *
   * @param aggregateId The aggregate of the workflow
   * @param expected What ran, without such a late CANCELED
   * @param tasksClosedByThisTest The tasks whose late CANCELED does not count
   */
  private void awaitWhatRanBesidesALateCancelationOf(
      final Long aggregateId,
      final String expected,
      final String... tasksClosedByThisTest) {

    awaitWhatRan(
        aggregateId,
        expected,
        whatRan -> expected.equals(withoutTheCancelationsOf(whatRan, tasksClosedByThisTest)));

  }

  private static String withoutTheCancelationsOf(
      final String whatRan,
      final String... tasks) {

    final var lateCancelations = Arrays
        .stream(tasks)
        .map("%s CANCELED"::formatted)
        .collect(Collectors.toSet());
    return Arrays
        .stream(whatRan.split(","))
        .filter(entry -> !lateCancelations.contains(entry))
        .collect(Collectors.joining(","));

  }

  private void awaitAmongWhatRan(
      final Long aggregateId,
      final String expected) {

    awaitWhatRan(aggregateId, expected, whatRan -> whatRan.contains(expected));

  }

  private void awaitWhatRan(
      final Long aggregateId,
      final String expected,
      final Predicate<String> reached) {

    Await.until(
        () -> reached.test(whatRan(aggregateId)),
        WAIT_AT_MOST,
        ASK_EVERY,
        "the workflow to have run '%s'".formatted(expected),
        () -> whatRan(aggregateId));

  }

  private String whatRan(
      final Long aggregateId) {

    return transactionTemplate
        .execute(status -> repository.findById(aggregateId).orElseThrow().getWhatRan());

  }

}
