package io.vanillabp.camunda8.springboot.it;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.TaskEvent;
import io.vanillabp.spi.service.TaskId;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of the test which cancels a running instance. The instance waits
 * either at a service task or at a Camunda-managed user task, as the aggregate says. Neither
 * task is ever completed, so the instance sits there while it is canceled. On the 8.10 alphas
 * an instance which held a Camunda-managed user task could not be canceled at all
 * (camunda/camunda#58193). That is fixed from 8.10.0-rc1 on, and the test covers both shapes.
 */
@Service
@WorkflowService(
    workflowAggregateClass = CanceledDockerAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "CancelableProcess"))
public class CanceledDockerWorkflowService {

  /**
   * How the workflow of an aggregate ended, as the application was told, keyed by aggregate
   * id. The test reads it next to the aggregate. So a notification which arrives after the
   * aggregate was read is still seen.
   */
  public static final Map<String, String> ENDED_AS = new ConcurrentHashMap<>();

  private final ProcessService<CanceledDockerAggregate> processService;

  public CanceledDockerWorkflowService(
      final ProcessService<CanceledDockerAggregate> processService) {

    this.processService = processService;

  }

  public CanceledDockerAggregate startWorkflow(
      final CanceledDockerAggregate aggregate) {

    return processService.startWorkflow(aggregate);

  }

  /**
   * An asynchronous task. It declares a <code>&#64;TaskId</code>, so the instance waits here
   * until somebody completes it, or until somebody cancels the instance.
   */
  @WorkflowTask(taskDefinition = "awaitCancelation")
  public void awaitCancelation(
      final CanceledDockerAggregate aggregate,
      @TaskId final String taskId) {

    aggregate.setOpenTaskId(taskId);

  }

  /**
   * The Camunda-managed user task. It records its key when it is created. A cancelation
   * reaches it as well, through the <code>canceling</code> listener of the task, and changes
   * nothing here.
   */
  @WorkflowTask(taskDefinition = "awaitCancelationAtAUserTask")
  public void awaitCancelationAtAUserTask(
      final CanceledDockerAggregate aggregate,
      @TaskId final String taskId,
      @TaskEvent final TaskEvent.Event event) {

    if (event == TaskEvent.Event.CREATED) {
      aggregate.setUserTaskId(taskId);
    }

  }

  @WorkflowEnded
  public void workflowEnded(
      final CanceledDockerAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));
    ENDED_AS.put(String.valueOf(aggregate.getId()), String.valueOf(end.kind()));

  }

}
