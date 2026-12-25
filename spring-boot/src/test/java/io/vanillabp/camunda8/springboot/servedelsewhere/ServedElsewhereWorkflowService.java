package io.vanillabp.camunda8.springboot.servedelsewhere;

import org.springframework.stereotype.Service;

import io.vanillabp.spi.process.ProcessService;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.WorkflowEnded;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * A workflow service with a method for one of the three message events of its model.
 */
@Service
@WorkflowService(
    workflowAggregateClass = ServedElsewhereAggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "ServedElsewhereProcess"))
public class ServedElsewhereWorkflowService {

  private final ProcessService<ServedElsewhereAggregate> processService;

  public ServedElsewhereWorkflowService(
      final ProcessService<ServedElsewhereAggregate> processService) {

    this.processService = processService;

  }

  public ServedElsewhereAggregate startWorkflow() {

    return processService.startWorkflow(new ServedElsewhereAggregate());

  }

  @WorkflowTask
  public void notifyCustomer(
      final ServedElsewhereAggregate aggregate) {

    aggregate.setTheCustomerWasNotified(true);

  }

  @WorkflowEnded
  public void workflowEnded(
      final ServedElsewhereAggregate aggregate) {

    aggregate.setTheWorkflowEnded(true);

  }

}
