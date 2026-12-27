package io.vanillabp.camunda8.springboot.messageevents;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;

import io.vanillabp.camunda8.springboot.messageevents.MessageEventsAggregate.Scenario;
import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.MultiInstanceElement;
import io.vanillabp.spi.service.MultiInstanceIndex;
import io.vanillabp.spi.service.MultiInstanceTotal;
import io.vanillabp.spi.service.TaskEvent;
import io.vanillabp.spi.service.TaskException;
import io.vanillabp.spi.service.TaskId;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of the test about message events. Every method but
 * {@link #handleRefusal} and {@link #takeOver} serves a message throw event or a message end
 * event.
 */
@Service
@WorkflowService(
    workflowAggregateClass = MessageEventsAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "MessageEventsProcess"))
public class MessageEventsWorkflowService {

  /**
   * How often the event which fails at first was delivered, by aggregate id. The aggregate
   * cannot count it, because the failure rolls the aggregate back.
   */
  static final Map<Long, AtomicInteger> DELIVERIES_TO_THE_WAREHOUSE = new ConcurrentHashMap<>();

  private final ProcessService<MessageEventsAggregate> processService;

  public MessageEventsWorkflowService(
      final ProcessService<MessageEventsAggregate> processService) {

    this.processService = processService;

  }

  public MessageEventsAggregate startWorkflow(
      final Scenario scenario) {

    final var aggregate = new MessageEventsAggregate();
    aggregate.setScenario(scenario);
    return processService.startWorkflow(aggregate);

  }

  public void complete(
      final MessageEventsAggregate aggregate) {

    processService.completeTask(aggregate, aggregate.getOpenTaskId());

  }

  public void refuse(
      final MessageEventsAggregate aggregate) {

    processService.cancelTask(aggregate, aggregate.getOpenTaskId(), "REFUSED");

  }

  public void takeOverFromOutside(
      final MessageEventsAggregate aggregate) {

    processService.correlateMessage(aggregate, "TakeOver");

  }

  @WorkflowTask
  public void notifyCustomer(
      final MessageEventsAggregate aggregate) {

    aggregate.ran("notifyCustomer");

  }

  /**
   * Wired by the id of the end event, not by its task definition. Both ways work for a task,
   * so both have to work for an event.
   */
  @WorkflowTask(id = "Event_ConfirmOrder")
  public void confirmTheOrder(
      final MessageEventsAggregate aggregate) {

    aggregate.ran("confirmOrder");

  }

  @WorkflowTask
  public void notifyPerItem(
      final MessageEventsAggregate aggregate,
      @MultiInstanceElement("Sub_PerItem") final String item,
      @MultiInstanceIndex("Sub_PerItem") final int index,
      @MultiInstanceTotal("Sub_PerItem") final int total) {

    aggregate.ran("notify %s#%d/%d".formatted(item, index, total));

  }

  @WorkflowTask
  public void confirmPerItem(
      final MessageEventsAggregate aggregate,
      @MultiInstanceElement("Sub_PerItem") final String item,
      @MultiInstanceIndex("Sub_PerItem") final int index,
      @MultiInstanceTotal("Sub_PerItem") final int total) {

    aggregate.ran("confirm %s#%d/%d".formatted(item, index, total));

  }

  @WorkflowTask
  public void reserveGoods(
      final MessageEventsAggregate aggregate) throws TaskException {

    aggregate.ran("reserveGoods");
    if (aggregate.getScenario() == Scenario.REFUSED_AT_THROW) {
      throw new TaskException("REFUSED");
    }

  }

  @WorkflowTask
  public void deliverGoods(
      final MessageEventsAggregate aggregate) throws TaskException {

    aggregate.ran("deliverGoods");
    throw new TaskException("REFUSED");

  }

  @WorkflowTask
  public void handleRefusal(
      final MessageEventsAggregate aggregate) {

    aggregate.ran("handleRefusal");

  }

  @WorkflowTask
  public void askSupplier(
      final MessageEventsAggregate aggregate,
      @TaskId final String taskId,
      @TaskEvent final TaskEvent.Event event) {

    waitFor("askSupplier", aggregate, taskId, event);

  }

  @WorkflowTask
  public void awaitReceipt(
      final MessageEventsAggregate aggregate,
      @TaskId final String taskId,
      @TaskEvent final TaskEvent.Event event) {

    waitFor("awaitReceipt", aggregate, taskId, event);

  }

  private static void waitFor(
      final String task,
      final MessageEventsAggregate aggregate,
      final String taskId,
      final TaskEvent.Event event) {

    aggregate.ran("%s %s".formatted(task, event));
    if (event == TaskEvent.Event.CREATED) {
      aggregate.setOpenTaskId(taskId);
    }

  }

  @WorkflowTask
  public void takeOver(
      final MessageEventsAggregate aggregate) {

    aggregate.ran("takeOver");

  }

  /**
   * Fails the first delivery. The model gives this event a second attempt.
   */
  @WorkflowTask
  public void notifyWarehouse(
      final MessageEventsAggregate aggregate) {

    final var delivery = DELIVERIES_TO_THE_WAREHOUSE
        .computeIfAbsent(aggregate.getId(), ignored -> new AtomicInteger())
        .incrementAndGet();
    if (delivery == 1) {
      throw new IllegalStateException("the warehouse does not answer the first time");
    }
    aggregate.ran("notifyWarehouse");

  }

  @WorkflowEnded
  public void workflowEnded(
      final MessageEventsAggregate aggregate) {

    aggregate.ran("ended");

  }

}
