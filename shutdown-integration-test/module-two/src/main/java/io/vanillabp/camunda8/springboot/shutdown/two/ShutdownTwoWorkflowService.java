package io.vanillabp.camunda8.springboot.shutdown.two;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of workflow module <code>shutdown-two</code>. It lies in the same jar as
 * the file <code>META-INF/workflow-module</code>, and that makes it part of the module.
 */
@Service
@WorkflowService(
    workflowAggregateClass = ShutdownTwoAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "ShutdownTwoProcess"))
public class ShutdownTwoWorkflowService {

  private final ProcessService<ShutdownTwoAggregate> processService;

  public ShutdownTwoWorkflowService(
      final ProcessService<ShutdownTwoAggregate> processService) {

    this.processService = processService;

  }

  /**
   * Starts a workflow of this module.
   *
   * @param id The id of the new aggregate
   * @return The aggregate
   */
  public ShutdownTwoAggregate startWorkflow(
      final String id) {

    final var aggregate = new ShutdownTwoAggregate();
    aggregate.setId(id);
    return processService.startWorkflow(aggregate);

  }

  @WorkflowTask(taskDefinition = "firstTwoStep")
  public void firstStep(
      final ShutdownTwoAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "first;");

  }

  @WorkflowTask(taskDefinition = "secondTwoStep")
  public void secondStep(
      final ShutdownTwoAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "second;");

  }

  @WorkflowEnded
  public void workflowEnded(
      final ShutdownTwoAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));

  }

}
