package io.vanillabp.camunda8.wiring;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import io.camunda.client.api.worker.JobHandler;
import io.vanillabp.camunda8.client.Camunda8CommandRetry;
import io.vanillabp.camunda8.client.Camunda8Drain;
import io.vanillabp.camunda8.client.Camunda8Errors;
import io.vanillabp.camunda8.client.Camunda8JobLease;
import io.vanillabp.camunda8.client.Camunda8Trail;
import io.vanillabp.integration.adapter.spi.AggregateSyncMode;
import io.vanillabp.integration.adapter.spi.observability.DeliveryLogContext;
import io.vanillabp.integration.adapter.spi.workflowstart.BpmsInitiatedStartContext;
import io.vanillabp.integration.adapter.spi.workflowstart.BpmsInitiatedStartInvoker;
import io.vanillabp.integration.adapter.spi.workflowstart.CallingWorkflow;
import io.vanillabp.integration.spi.observability.BpmsStep;
import io.vanillabp.integration.spi.observability.DebugTrail;
import io.vanillabp.integration.spi.observability.LogContext;
import io.vanillabp.spi.service.BpmsStartTrigger;
import lombok.extern.slf4j.Slf4j;

/**
 * Consumes the execution-listener jobs of the start events of a process. That means EVERY
 * start event, the plain one included. The listener gates the workflow. Nothing of the
 * process runs before this job is completed. VanillaBP needs exactly this window. In it,
 * it decides what this start is. And where nobody started the workflow through VanillaBP,
 * it asks the application for its workflow aggregate and writes its id into the instance.
 * <p>
 * The name the cluster holds for a workflow is the process variable named after the id
 * attribute of the workflow aggregate. Every other part of this adapter reads it there as
 * well. The job fetches every variable. So the core finds that name, and the handler does
 * not have to know the attribute. See decision 49 in the repository's DECISIONS.md.
 * <p>
 * The job is completed with the ID of the aggregate plus the values shared per
 * {@code @SyncWithBPMS}. The ID is named after the ID attribute of the aggregate, which is
 * how this adapter addresses workflows. A failing build fails the job with no retries left.
 * So the first failure raises the incident an operator acts on. Building the aggregate may
 * write, and nobody modelled this listener, so nobody asked for a second attempt. A workflow
 * without an aggregate could never be processed, so it waits at the start event for the
 * operator. Why the handler leaves no retry is decision 83 in the repository's DECISIONS.md.
 * <p>
 * While the workflow module is shutting down, the job is left to its lock instead. A
 * listener cut off by a restart is not a defect of the application. The cluster hands the
 * job out again with its retries intact. Both commands this handler sends back are
 * repeated where the cluster rejected them for backpressure.
 * <p>
 * A job the cluster no longer holds is a late answer and not a failure. A redelivery
 * answered it first, or the instance ended another way. So either command which meets it
 * writes a debug line, and the handler goes on.
 * <p>
 * Why the start event carries a listener the adapter injected is decision 5 in the repository's
 * DECISIONS.md; why this handler stays silent about a job during shutdown is decision 6 in the repository's
 * DECISIONS.md.
 */
@Slf4j
public class Camunda8BpmsInitiatedStartHandler implements JobHandler {

  private final String adapterId;

  private final String workflowModuleId;

  /**
   * The PLAIN BPMN process id (what the application and the core know).
   */
  private final String bpmnProcessId;

  private final String startEventId;

  private final BpmsStartTrigger.Kind kind;

  private final String signalName;

  private final BpmsInitiatedStartInvoker bpmsInitiatedStartInvoker;

  /**
   * The variable which holds the id of the started workflow. It is needed to tell whether a
   * caller can have left its own id there, so it is asked only where a job names a caller. The
   * answer <code>null</code> means that no caller is named.
   */
  private final Supplier<String> idVariable;

  private final BinaryOperator<String> plainProcessId;

  /**
   * What the workflow module has in flight, and whether it is going down.
   * Never <code>null</code>. A handler built without one (tests) gets a drain of its own,
   * which never shuts down.
   */
  private final Camunda8Drain drain;

  /**
   * What kind of worker this is, in the messages about a shutdown.
   */
  static final String KIND = "start-event listener";

  /**
   * Whether the incident of a failed job carries the stack trace. May be
   * <code>null</code> (tests). Then
   * {@link Camunda8ReportErrorsAsStackTraceResolver#DEFAULT_REPORT_ERRORS_AS_STACK_TRACE}
   * applies.
   */
  private final Camunda8ReportErrorsAsStackTraceResolver reportErrorsAsStackTraceResolver;

  /**
   * Builds the handler of one start event. The deployment service calls it. The drain and the
   * resolver may be <code>null</code>, and each one says here what that means.
   *
   * @param adapterId The adapter id this handler belongs to
   * @param workflowModuleId The workflow module the start event belongs to
   * @param bpmnProcessId The PLAIN BPMN process id the start event belongs to
   * @param startEventId The BPMN element id of the start event
   * @param kind What fires the start event: a timer, a signal or a condition
   * @param signalName The signal name where the kind is a signal, <code>null</code> otherwise
   * @param bpmsInitiatedStartInvoker What the platform calls when the cluster starts a workflow
   * @param drain Where the running handler is counted, or <code>null</code> for a drain of its own
   * @param reportErrorsAsStackTraceResolver Answers whether an incident carries the stack
   *          trace, or <code>null</code> for no stack trace
   */
  public Camunda8BpmsInitiatedStartHandler(
      final String adapterId,
      final String workflowModuleId,
      final String bpmnProcessId,
      final String startEventId,
      final BpmsStartTrigger.Kind kind,
      final String signalName,
      final BpmsInitiatedStartInvoker bpmsInitiatedStartInvoker,
      final Camunda8Drain drain,
      final Camunda8ReportErrorsAsStackTraceResolver reportErrorsAsStackTraceResolver) {

    this(
        adapterId, workflowModuleId, bpmnProcessId, startEventId, kind, signalName, bpmsInitiatedStartInvoker, drain, reportErrorsAsStackTraceResolver, null, (
            callerWorkflowModuleId,
            callerBpmnProcessId) -> callerBpmnProcessId);

  }

  /**
   * Builds the handler of one start event which can also say who called the started workflow.
   *
   * @param adapterId The adapter id this handler belongs to
   * @param workflowModuleId The workflow module the start event belongs to
   * @param bpmnProcessId The PLAIN BPMN process id the start event belongs to
   * @param startEventId The BPMN element id of the start event
   * @param kind What fires the start event: a timer, a signal or a condition
   * @param signalName The signal name where the kind is a signal, <code>null</code> otherwise
   * @param bpmsInitiatedStartInvoker What the platform calls when the cluster starts a workflow
   * @param drain Where the running handler is counted, or <code>null</code> for a drain of its own
   * @param reportErrorsAsStackTraceResolver Answers whether an incident carries the stack
   *          trace, or <code>null</code> for no stack trace
   * @param idVariable Answers which variable holds the id of the started workflow, or
   *          <code>null</code> if a caller shall not be named
   * @param plainProcessId Turns a process id of the cluster into the one the application wrote. It
   *          gets the workflow module of the caller first, or <code>null</code> where the caller
   *          does not say it
   */
  public Camunda8BpmsInitiatedStartHandler(
      final String adapterId,
      final String workflowModuleId,
      final String bpmnProcessId,
      final String startEventId,
      final BpmsStartTrigger.Kind kind,
      final String signalName,
      final BpmsInitiatedStartInvoker bpmsInitiatedStartInvoker,
      final Camunda8Drain drain,
      final Camunda8ReportErrorsAsStackTraceResolver reportErrorsAsStackTraceResolver,
      final Supplier<String> idVariable,
      final BinaryOperator<String> plainProcessId) {

    this.idVariable = idVariable;
    this.plainProcessId = plainProcessId;

    this.reportErrorsAsStackTraceResolver = reportErrorsAsStackTraceResolver;
    this.drain = drain == null
        ? new Camunda8Drain(adapterId, workflowModuleId)
        : drain;
    this.adapterId = adapterId;
    this.workflowModuleId = workflowModuleId;
    this.bpmnProcessId = bpmnProcessId;
    this.startEventId = startEventId;
    this.kind = kind;
    this.signalName = signalName;
    this.bpmsInitiatedStartInvoker = bpmsInitiatedStartInvoker;

  }

  @Override
  public void handle(
      final JobClient client,
      final ActivatedJob job) {

    drain.jobStarted(job.getKey(), KIND, startEventId, bpmnProcessId);
    final var start = contextOf(job);
    try (var ignored = DeliveryLogContext.ofStart(workflowModuleId, bpmnProcessId, start)) {
      LogContext.add(LogContext.DELIVERY_ID, String.valueOf(job.getKey()));
      Camunda8Trail.received(KIND, job);
      try {
        reportTheStart(client, job, start);
      } catch (final RuntimeException e) {
        Camunda8Trail.leftToTheClient(job, e);
        throw e;
      }
    } finally {
      drain.jobFinished(job.getKey());
    }

  }

  private void reportTheStart(
      final JobClient client,
      final ActivatedJob job,
      final BpmsInitiatedStartContext start) {

    try {

      final var result = bpmsInitiatedStartInvoker
          .startWorkflowByBpms(workflowModuleId, bpmnProcessId, start);
      LogContext.add(LogContext.WORKFLOW_AGGREGATE_ID, result.workflowAggregateId());

      log
          .debug(
              "Camunda8[{}]: '{}' of workflow module '{}' started at start event '{}' - workflow "
                  + "aggregate '{}' {}",
              adapterId,
              bpmnProcessId,
              workflowModuleId,
              startEventId,
              result.workflowAggregateId(),
              result.created()
                  ? "built by the application, which named the workflow"
                  : "exists already, so this workflow is already ours");

      final var variables = result.variables();
      DebugTrail.step(BpmsStep.HANDED_BACK_TO_BPMS, "job {} is complete", job.getKey());
      Camunda8CommandRetry.sendUnlessTheJobIsGone(
          adapterId,
          "completion",
          job.getKey(),
          startEventId,
          job.getDeadline(),
          drain::isShuttingDown,
          () -> Camunda8Trail.call(Camunda8JobLease
              .withToken(client.newCompleteCommand(job.getKey()), Camunda8JobLease.tokenOf(job))
              .variables(variables), "CompleteJob {}", job.getKey()));

    } catch (final Exception e) {
      // While the module is going down, the failure comes from the shutdown and not from
      // the application. The job keeps its lock and its retries.
      if (drain.leaveJobToItsLock(job.getKey(), KIND, startEventId, e)) {
        return;
      }
      // no retry left, whatever the job carries. Nobody modelled this listener, so nobody
      // asked for a second attempt, and the work may have written. The one retry in the
      // model is for a delivery the gateway lost. See decision 83 in the repository's
      // DECISIONS.md. A version the cluster still holds may carry the default of three,
      // and this answer covers it as well.
      final var retriesLeft = 0;
      log.warn(
          "Camunda8[{}]: building the workflow aggregate for the start event '{}' of BPMN process '{}' "
              + "(job '{}') failed - failing the job with {} retries left, so the cluster raises an incident",
          adapterId,
          startEventId,
          bpmnProcessId,
          job.getKey(),
          retriesLeft,
          e);
      Camunda8Trail.handedBackAsFailed(job, e, retriesLeft, null);
      Camunda8CommandRetry.sendUnlessTheJobIsGone(
          adapterId,
          "failure",
          job.getKey(),
          startEventId,
          job.getDeadline(),
          drain::isShuttingDown,
          () -> {
            // no backoff, because no attempt is left. There is nothing to delay.
            final var command = client
                .newFailCommand(job.getKey())
                .retries(retriesLeft);
            Camunda8Trail.call(Camunda8JobLease
                .withToken(
                    command
                        .errorMessage(Camunda8Errors
                            .incidentMessage(e, Camunda8ReportErrorsAsStackTraceResolver
                                .resolve(reportErrorsAsStackTraceResolver, workflowModuleId, bpmnProcessId, null))),
                    Camunda8JobLease.tokenOf(job)),
                "FailJob {}", job.getKey());
          });
    }

  }

  private BpmsInitiatedStartContext contextOf(
      final ActivatedJob job) {

    return new BpmsInitiatedStartContext() {

      /**
       * Read when somebody asks first. A job whose variables cannot be read has to fail like
       * any other, and not before anybody handles its failure.
       */
      private Map<String, Object> variables;

      @Override
      public String getAdapterId() {
        return adapterId;
      }

      @Override
      public String getStartEventId() {
        return startEventId;
      }

      @Override
      public BpmsStartTrigger.Kind getKind() {
        return kind;
      }

      @Override
      public String getSignalName() {
        return signalName;
      }

      @Override
      public Map<String, Object> getVariables() {
        if (variables == null) {
          // whatever the model set before the start event completed: an input mapping of
          // the start event, or the payload a broadcast signal carried
          //
          // not Map.copyOf. The cluster holds a variable set to null as a value like any other,
          // and Map.copyOf throws on it. The native image test ran into exactly that. The start
          // died with a NullPointerException nobody could read.
          variables = Collections.unmodifiableMap(new LinkedHashMap<>(job.getVariablesAsMap()));
        }
        return variables;
      }

      @Override
      public CallingWorkflow getCallingWorkflow() {
        return Camunda8IdOfTheCaller.of(getVariables(), idVariable, plainProcessId);
      }

      @Override
      public String getNativeInstanceId() {
        return String.valueOf(job.getProcessInstanceKey());
      }

      @Override
      public String getProcessVersion() {
        return String.valueOf(job.getProcessDefinitionVersion());
      }

      @Override
      public AggregateSyncMode getAggregateSyncMode() {
        // a remote BPMS holds the values it evaluates. So what the aggregate shares
        // has to travel with the completion of this job.
        return AggregateSyncMode.FULL;
      }

    };

  }

}
