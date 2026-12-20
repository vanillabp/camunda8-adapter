package io.vanillabp.camunda8.springboot.it;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.TaskId;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of the process which calls another workflow. It does NOT list the
 * called process as a secondary process. That process belongs to another workflow service
 * with another aggregate, and a process may belong to one aggregate only.
 */
@Service
@WorkflowService(
    workflowAggregateClass = OwnAggregateCallerDockerAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "OwnAggregateCallerProcess"))
public class OwnAggregateCallerDockerWorkflowService {

  /**
   * Every end which the application was told about, keyed by aggregate id. A list and not
   * a single value, so a second report of the same end shows up.
   */
  public static final Map<String, List<String>> ENDS = new ConcurrentHashMap<>();

  private final ProcessService<OwnAggregateCallerDockerAggregate> processService;

  private final OwnAggregateCallerDockerAggregateRepository repository;

  public OwnAggregateCallerDockerWorkflowService(
      final ProcessService<OwnAggregateCallerDockerAggregate> processService,
      final OwnAggregateCallerDockerAggregateRepository repository) {

    this.processService = processService;
    this.repository = repository;

  }

  public OwnAggregateCallerDockerAggregate startWorkflow(
      final OwnAggregateCallerDockerAggregate aggregate) {

    return processService.startWorkflow(aggregate);

  }

  /**
   * Completes the task the caller waits at after the call.
   *
   * @param aggregateId The caller's aggregate
   */
  public void completeTheOpenTask(
      final String aggregateId) {

    final var aggregate = repository.findById(aggregateId).orElseThrow();
    processService.completeTask(aggregate, aggregate.getOpenTaskId());

  }

  /**
   * The task after the call. It declares a <code>&#64;TaskId</code>, so the instance waits
   * here until the test completes it.
   */
  @WorkflowTask(taskDefinition = "awaitInTheCaller")
  public void awaitInTheCaller(
      final OwnAggregateCallerDockerAggregate aggregate,
      @TaskId final String taskId) {

    aggregate.setOpenTaskId(taskId);

  }

  @WorkflowEnded
  public void workflowEnded(
      final OwnAggregateCallerDockerAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));
    ENDS
        .computeIfAbsent(aggregate.getId(), id -> new CopyOnWriteArrayList<>())
        .add(String.valueOf(end.kind()));

  }

}
