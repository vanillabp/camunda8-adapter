package io.vanillabp.camunda8.springboot.shutdown.three;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.WorkflowEnd;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of workflow module <code>shutdown-three</code>. It lies in the same jar as
 * the file <code>META-INF/workflow-module</code>, and that makes it part of the module.
 */
@Service
@WorkflowService(
    workflowAggregateClass = ShutdownThreeAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "ShutdownThreeProcess"))
public class ShutdownThreeWorkflowService {

  private final ProcessService<ShutdownThreeAggregate> processService;

  public ShutdownThreeWorkflowService(
      final ProcessService<ShutdownThreeAggregate> processService) {

    this.processService = processService;

  }

  /**
   * Starts a workflow of this module.
   *
   * @param id The id of the new aggregate
   * @return The aggregate
   */
  public ShutdownThreeAggregate startWorkflow(
      final String id) {

    final var aggregate = new ShutdownThreeAggregate();
    aggregate.setId(id);
    return processService.startWorkflow(aggregate);

  }

  @WorkflowTask(taskDefinition = "firstThreeStep")
  public void firstStep(
      final ShutdownThreeAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "first;");

  }

  @WorkflowTask(taskDefinition = "secondThreeStep")
  public void secondStep(
      final ShutdownThreeAggregate aggregate) {

    aggregate.setStepsDone(aggregate.getStepsDone()
        + "second;");

  }

  @WorkflowEnded
  public void workflowEnded(
      final ShutdownThreeAggregate aggregate,
      final WorkflowEnd end) {

    aggregate.setEndedAs(String.valueOf(end.kind()));

  }

}
