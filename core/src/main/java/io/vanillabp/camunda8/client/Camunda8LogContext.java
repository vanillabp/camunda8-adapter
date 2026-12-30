package io.vanillabp.camunda8.client;

import java.util.HashMap;
import java.util.function.Supplier;

import org.slf4j.MDC;

import io.camunda.client.api.response.ActivatedJob;
import io.vanillabp.integration.spi.observability.LogContext;

/**
 * Opens the logging context where neither the core nor
 * {@link io.vanillabp.integration.adapter.spi.observability.DeliveryLogContext} does. The lines
 * of the trail end with that context. Without it, a line would not say which adapter and which
 * workflow it is about.
 */
public final class Camunda8LogContext {

  private Camunda8LogContext() {
  }

  /**
   * The context of a call to the cluster which belongs to no action of the application. The start
   * makes such calls, and so do the housekeeping of the core and the health check.
   *
   * @param adapterId The adapter which calls its cluster
   * @param workflowModuleId The workflow module, <code>null</code> where the call is about none
   * @param bpmnProcessId The BPMN process, <code>null</code> where the call is about none
   * @param workflowAggregateId The workflow aggregate, <code>null</code> where the call is about
   *          none
   * @return The context, to be closed after the call. <code>null</code> where this thread has a
   *         context already, which a <code>try</code> block accepts
   */
  public static LogContext unlessThereIsOne(
      final String adapterId,
      final String workflowModuleId,
      final String bpmnProcessId,
      final Object workflowAggregateId) {

    return thereIsOne()
        ? null
        : LogContext
            .open(
                null,
                workflowModuleId,
                bpmnProcessId,
                workflowAggregateId == null
                    ? null
                    : workflowAggregateId.toString())
            .with(LogContext.ADAPTER, adapterId);

  }

  /**
   * The context of a listener job whose handler opened none. An extension brings such handlers.
   *
   * @param adapterId The adapter whose worker delivered the job
   * @param workflowModuleId The workflow module of the worker
   * @param bpmnProcessId The BPMN process, as the application knows it
   * @param taskDefinition The task definition or the job type, as the application knows it
   * @param job The job
   * @return The context, to be closed when the job is answered. <code>null</code> where this
   *         thread has a context already, which a <code>try</code> block accepts
   */
  public static LogContext ofTheJobUnlessThereIsOne(
      final String adapterId,
      final String workflowModuleId,
      final String bpmnProcessId,
      final String taskDefinition,
      final ActivatedJob job) {

    return thereIsOne()
        ? null
        : LogContext
            .open(LogContext.ACTION_TASK_DELIVERY, workflowModuleId, bpmnProcessId, null)
            .with(LogContext.ADAPTER, adapterId)
            .with(LogContext.WORKFLOW_ID, String.valueOf(job.getProcessInstanceKey()))
            .with(LogContext.TASK_DEFINITION, taskDefinition)
            .with(LogContext.DELIVERY_ID, String.valueOf(job.getKey()));

  }

  /**
   * Keeps the context of this moment for work which runs later. The check in front of a commit is
   * such work: the call which asked for it has returned by then, and its context is closed.
   *
   * @return Opens the same context again, to be closed when that work is done
   */
  public static Supplier<LogContext> ofThisMoment() {

    final var values = new HashMap<String, String>();
    LogContext.KEYS.forEach(key -> values.put(key, MDC.get(key)));
    return () -> {
      final var context = LogContext
          .open(
              values.get(LogContext.ACTION),
              values.get(LogContext.WORKFLOW_MODULE),
              values.get(LogContext.BPMN_PROCESS),
              values.get(LogContext.WORKFLOW_AGGREGATE_ID));
      values.forEach(context::with);
      return context;
    };

  }

  private static boolean thereIsOne() {

    return (MDC.get(LogContext.ACTION) != null) || (MDC.get(LogContext.ADAPTER) != null);

  }

}
