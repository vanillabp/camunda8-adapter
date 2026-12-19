package io.vanillabp.camunda8.loadtest;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.vanillabp.loadharness.LoadAggregate;
import io.vanillabp.loadharness.LoadProcess;
import io.vanillabp.loadharness.LoadTasks;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.TaskId;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * The workflow service of the load process. Its tasks hand on to {@link LoadTasks} of the
 * harness, like the applications of the platform's load run do.
 * <p>
 * Two methods also tell the driver what happened, because here the cluster decides when a
 * workflow goes on and not the driver. They tell it only after the commit. Before the commit
 * the task id is not saved yet, and the workflow has not ended for anybody else yet.
 */
@Service
@WorkflowService(
    workflowAggregateClass = LoadAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = LoadProcess.BPMN_PROCESS_ID))
public class LoadWorkflowService {

  /**
   * How many service tasks <code>LoadProcess.bpmn</code> holds, the same number as the
   * platform's load run uses.
   */
  static final int SERVICE_TASKS = 3;

  private final ClusterLoadDriver driver;

  /**
   * A workflow service which reports to the given driver.
   *
   * @param driver The driver of the round
   */
  public LoadWorkflowService(
      final ClusterLoadDriver driver) {

    this.driver = driver;

  }

  /**
   * A service task, which completes when this method returns.
   *
   * @param aggregate The workflow aggregate
   */
  @WorkflowTask(taskDefinition = LoadProcess.STEP)
  public void step(
      final LoadAggregate aggregate) {

    LoadTasks.step(aggregate);

  }

  /**
   * The task which the application completes later.
   *
   * @param aggregate The workflow aggregate
   * @param taskId The id of the task
   */
  @WorkflowTask(taskDefinition = LoadProcess.WAIT)
  public void waitForTheApplication(
      final LoadAggregate aggregate,
      @TaskId final String taskId) {

    LoadTasks.waitForTheApplication(aggregate, taskId);
    final var aggregateId = aggregate.getId();
    afterCommit(() -> driver.waitTaskDelivered(aggregateId));

  }

  /**
   * The end of a workflow, which is the end of its part of the work.
   *
   * @param aggregate The workflow aggregate
   */
  @WorkflowEnded
  public void workflowEnded(
      final LoadAggregate aggregate) {

    final var aggregateId = aggregate.getId();
    afterCommit(() -> driver.workflowEnded(aggregateId));

  }

  private static void afterCommit(
      final Runnable action) {

    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      action.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

      @Override
      public void afterCommit() {

        action.run();

      }

    });

  }

}
