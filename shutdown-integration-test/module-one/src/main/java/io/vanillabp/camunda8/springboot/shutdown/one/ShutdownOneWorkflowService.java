package io.vanillabp.camunda8.springboot.shutdown.one;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of workflow module <code>shutdown-one</code>. It lies in the same jar as
 * the file <code>META-INF/workflow-module</code>, and that makes it part of the module.
 */
@Service
@WorkflowService(
    workflowAggregateClass = ShutdownOneAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "ShutdownOneProcess"))
public class ShutdownOneWorkflowService {

  private final ProcessService<ShutdownOneAggregate> processService;

  public ShutdownOneWorkflowService(
      final ProcessService<ShutdownOneAggregate> processService) {

    this.processService = processService;

  }

  /**
   * Starts a workflow of this module.
   *
   * @param id The id of the new aggregate
   * @return The aggregate
   */
  public ShutdownOneAggregate startWorkflow(
      final String id) {

    final var aggregate = new ShutdownOneAggregate();
    aggregate.setId(id);
    return processService.startWorkflow(aggregate);

  }

  @WorkflowTask(taskDefinition = "firstOneStep")
  public void firstStep(
      final ShutdownOneAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "first;");

  }

  @WorkflowTask(taskDefinition = "secondOneStep")
  public void secondStep(
      final ShutdownOneAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "second;");

  }

  @WorkflowEnded
  public void workflowEnded(
      final ShutdownOneAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));

  }

}
