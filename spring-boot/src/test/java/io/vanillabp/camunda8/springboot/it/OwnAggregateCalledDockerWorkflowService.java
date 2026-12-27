package io.vanillabp.camunda8.springboot.it;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.BpmsStartTrigger;
import io.vanillabp.spi.service.TaskId;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowStartedByBpms;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of the process which a call activity starts, while it is the
 * <code>bpmnProcess</code> of this service and so a workflow of its own. Its start builds a
 * new aggregate, and its end is reported here, apart from the end of the caller.
 */
@Service
@WorkflowService(
    workflowAggregateClass = OwnAggregateCalledDockerAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "OwnAggregateCalledProcess"))
public class OwnAggregateCalledDockerWorkflowService {

  /**
   * How often the application was asked to build an aggregate for this process.
   */
  public static final AtomicInteger STARTS = new AtomicInteger();

  /**
   * Every end which the application was told about, keyed by aggregate id. A list and not
   * a single value, so a second report of the same end shows up.
   */
  public static final Map<String, List<String>> ENDS = new ConcurrentHashMap<>();

  private final ProcessService<OwnAggregateCalledDockerAggregate> processService;

  private final OwnAggregateCalledDockerAggregateRepository repository;

  public OwnAggregateCalledDockerWorkflowService(
      final ProcessService<OwnAggregateCalledDockerAggregate> processService,
      final OwnAggregateCalledDockerAggregateRepository repository) {

    this.processService = processService;
    this.repository = repository;

  }

  /**
   * Completes the task the called process waits at.
   *
   * @param aggregateId The aggregate of the called workflow
   */
  public void completeTheOpenTask(
      final String aggregateId) {

    final var aggregate = repository.findById(aggregateId).orElseThrow();
    processService.completeTask(aggregate, aggregate.getOpenTaskId());

  }

  /**
   * Builds the aggregate of the called workflow. The call activity hands no variable down,
   * so the instance carries no id of the caller here.
   *
   * @param trigger What the cluster fired
   * @return The new aggregate
   */
  @WorkflowStartedByBpms
  public OwnAggregateCalledDockerAggregate aggregateOfTheCalledWorkflow(
      final BpmsStartTrigger trigger) {

    STARTS.incrementAndGet();
    final var aggregate = new OwnAggregateCalledDockerAggregate();
    aggregate.setId("called-"
        + UUID.randomUUID());
    return aggregate;

  }

  /**
   * The task of the called process. It declares a <code>&#64;TaskId</code>, so the instance
   * waits here until the test completes it or cancels the caller.
   */
  @WorkflowTask(taskDefinition = "awaitInTheCalled")
  public void awaitInTheCalled(
      final OwnAggregateCalledDockerAggregate aggregate,
      @TaskId final String taskId) {

    aggregate.setOpenTaskId(taskId);

  }

  @WorkflowEnded
  public void workflowEnded(
      final OwnAggregateCalledDockerAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));
    ENDS
        .computeIfAbsent(aggregate.getId(), id -> new CopyOnWriteArrayList<>())
        .add(String.valueOf(end.kind()));

  }

}
