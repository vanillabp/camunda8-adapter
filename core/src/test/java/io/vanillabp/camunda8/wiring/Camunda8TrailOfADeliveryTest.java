package io.vanillabp.camunda8.wiring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Answers;
import org.mockito.Mockito;
import org.slf4j.MDC;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.client.api.command.CompleteJobCommandStep1;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.search.enums.JobKind;
import io.camunda.client.api.search.enums.ListenerEventType;
import io.camunda.client.api.worker.JobClient;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration.AsyncTaskMaxAgeAction;
import io.vanillabp.camunda8.client.Camunda8Drain;
import io.vanillabp.camunda8.client.TrailRecorder;
import io.vanillabp.integration.adapter.spi.workflowend.WorkflowEndedInvoker;
import io.vanillabp.integration.adapter.spi.workflowstart.BpmsInitiatedStartInvoker;
import io.vanillabp.integration.adapter.spi.workflowstart.BpmsInitiatedStartResult;
import io.vanillabp.integration.adapter.spi.workflowtask.WorkflowTaskInvoker;
import io.vanillabp.integration.adapter.spi.workflowtask.WorkflowTaskOutcome;
import io.vanillabp.integration.spi.observability.LogContext;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.spi.service.BpmsStartTrigger;

/**
 * Every kind of job is in the trail from the worker to the answer the cluster got, and every
 * line names the workflow. The core writes its own steps in between. It is a mock here, so the
 * tests of each platform show the two together.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TrailOfADeliveryTest {

  private static final String PERSONAL = "Jane Doe";

  @RegisterExtension
  private final TrailRecorder trail = new TrailRecorder();

  private final CamundaClient camundaClient = mock(CamundaClient.class, RETURNS_DEEP_STUBS);

  private final JobClient jobClient = mock(JobClient.class, RETURNS_DEEP_STUBS);

  private final Camunda8Drain drain = new Camunda8Drain("c8", "test-module");

  private final WorkflowTaskInvoker invoker = mock(WorkflowTaskInvoker.class);

  private static ActivatedJob job(
      final String type,
      final JobKind kind,
      final ListenerEventType event) {

    final var job = mock(ActivatedJob.class);
    when(job.getKey()).thenReturn(4711L);
    when(job.getProcessInstanceKey()).thenReturn(815L);
    when(job.getElementId()).thenReturn("Element");
    when(job.getRetries()).thenReturn(3);
    when(job.getBpmnProcessId()).thenReturn("TestProcess");
    when(job.getType()).thenReturn(type);
    when(job.getKind()).thenReturn(kind);
    when(job.getListenerEventType()).thenReturn(event);
    when(job.getVariablesAsMap()).thenReturn(Map.of("id", "42", "name", PERSONAL));
    when(job.getDeadline()).thenReturn(System.currentTimeMillis() + 60_000);
    return job;

  }

  private static ActivatedJob taskJob() {

    return job("someTask", JobKind.BPMN_ELEMENT, ListenerEventType.UNSPECIFIED);

  }

  private Camunda8JobHandler taskHandler() {

    return Camunda8JobHandler
        .builder()
        .adapterId("c8")
        .workflowModuleId("test-module")
        .camundaClient(camundaClient)
        .workflowTaskInvoker(invoker)
        .asyncTaskLockRenewal(Duration.ofHours(1))
        .asyncTaskMaxAgeAction(AsyncTaskMaxAgeAction.INCIDENT)
        .drain(drain)
        .build();

  }

  private void theApplicationAnswers(
      final WorkflowTaskOutcome outcome) {

    when(invoker.resolveWorkflowAggregateIdName("test-module", "TestProcess")).thenReturn("id");
    when(invoker.workflowTaskHandlerExists(anyString(), anyString(), anyString())).thenReturn(true);
    when(invoker.syncedWorkflowAggregateValues(anyString(), anyString(), anyString(), any()))
        .thenReturn(Map.of("name", PERSONAL));
    when(invoker.invokeWorkflowTask(anyString(), anyString(), any())).thenReturn(outcome);

  }

  private void theApplicationFails() {

    theApplicationAnswers(null);
    when(invoker.invokeWorkflowTask(anyString(), anyString(), any()))
        .thenThrow(new IllegalStateException(PERSONAL));

  }

  private static ClientHttpException refusal(
      final int status) {

    return new ClientHttpException(PERSONAL, status, PERSONAL);

  }

  private void theCompletionIsRefusedWith(
      final RuntimeException refusal) {

    final var command = mock(CompleteJobCommandStep1.class, Answers.RETURNS_SELF);
    when(command.send()).thenThrow(refusal);
    when(jobClient.newCompleteCommand(4711L)).thenReturn(command);

  }

  @AfterEach
  public void everyLineNamesTheWorkflowAndNoValue() {

    assertFalse(trail.lines().isEmpty());
    for (final var line : trail.lines()) {
      assertFalse(line.contains(PERSONAL), line);
      assertTrue(line.contains("adapter=c8"), line);
      assertTrue(line.contains("workflow.module=test-module"), line);
      assertTrue(line.contains("bpmn.process=TestProcess"), line);
      assertTrue(line.contains("workflow.id=815"), line);
      assertTrue(line.contains("delivery.id=4711"), line);
    }
    LogContext.KEYS.forEach(key -> assertNull(MDC.get(key), key
        + " was left behind on the thread of the worker"));

  }

  private void assertEveryLineAfterTheFirstNamesTheAggregate() {

    trail
        .lines()
        .stream()
        .skip(1)
        .forEach(line -> assertTrue(line.contains("workflow.aggregate.id=42"), line));

  }

  @Test
  @DisplayName("A service task is followed from the worker to its completion")
  public void aTaskIsCompleted() {

    theApplicationAnswers(WorkflowTaskOutcome.completed());

    taskHandler().handle(jobClient, taskJob());

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());
    final var received = trail.lines().getFirst();
    assertTrue(
        received.startsWith("RECEIVED_FROM_BPMS: task job 4711 of type 'someTask' for element 'Element'"),
        received);
    assertTrue(received.contains("action=TASK_DELIVERY"), received);
    assertTrue(received.contains("task.definition=someTask, task.id=4711"), received);
    assertTrue(trail.lines().get(2).startsWith("CALLING_BPMS: CompleteJob 4711 ["), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

  }

  @Test
  @DisplayName("A failed task says how many retries are left and when the next one comes")
  public void aTaskFails() {

    theApplicationFails();

    taskHandler().handle(jobClient, taskJob());

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());
    assertTrue(
        trail
            .lines()
            .get(1)
            .startsWith(
                "HANDED_BACK_TO_BPMS: job 4711 failed with java.lang.IllegalStateException, 2 retries left, "
                    + "the next one in PT10S ["),
        trail.toString());
    assertTrue(trail.lines().get(2).startsWith("CALLING_BPMS: FailJob 4711 ["), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

  }

  @Test
  @DisplayName("A failed task without retries says that the cluster raises an incident")
  public void aTaskRaisesAnIncident() {

    theApplicationFails();
    final var job = taskJob();
    when(job.getRetries()).thenReturn(1);

    taskHandler().handle(jobClient, job);

    assertTrue(trail.lines().get(1).contains("no retries left, so the cluster raises an incident"), trail
        .toString());

  }

  @Test
  @DisplayName("A job which names no aggregate is in the trail as well")
  public void aJobWithoutAnAggregate() {

    theApplicationAnswers(WorkflowTaskOutcome.completed());
    final var job = taskJob();
    when(job.getVariablesAsMap()).thenReturn(Map.of());

    taskHandler().handle(jobClient, job);

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());

  }

  @Test
  @DisplayName("A BPMN error is named by its code")
  public void aTaskRaisesABpmnError() {

    theApplicationAnswers(WorkflowTaskOutcome.bpmnError("REJECTED", PERSONAL));

    taskHandler().handle(jobClient, taskJob());

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());
    assertTrue(trail.lines().get(1).contains("job 4711 raises the BPMN error 'REJECTED'"), trail.toString());
    assertTrue(trail.lines().get(2).startsWith("CALLING_BPMS: ThrowError for job 4711 ["), trail.toString());

  }

  @Test
  @DisplayName("A task which stays open says so, and its lock is renewed")
  public void aTaskStaysOpen() {

    theApplicationAnswers(WorkflowTaskOutcome.completionPending(Duration.ofMinutes(1), false));

    taskHandler().handle(jobClient, taskJob());

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());
    assertTrue(trail.lines().get(1).contains("job 4711 stays open until the application"), trail.toString());
    assertTrue(trail.lines().get(2).contains("UpdateJobTimeout of job 4711"), trail.toString());

  }

  @Test
  @DisplayName("A task which is open for too long raises an incident")
  public void aTaskIsOverdue() {

    theApplicationAnswers(WorkflowTaskOutcome.completionPending(Duration.ofDays(31), true));

    taskHandler().handle(jobClient, taskJob());

    assertTrue(trail.lines().get(1).contains("is open for PT744H, which is longer than allowed"), trail
        .toString());
    assertTrue(trail.lines().get(2).startsWith("CALLING_BPMS: FailJob 4711 ["), trail.toString());

  }

  @Test
  @DisplayName("A completion which comes too late says so, whichever answer the cluster gives")
  public void aCompletionComesTooLate() {

    theApplicationAnswers(WorkflowTaskOutcome.bpmnError("REJECTED", "x"));
    when(jobClient.newThrowErrorCommand(4711L).errorCode("REJECTED").errorMessage("x").variables(any(Map.class))
        .send()).thenThrow(refusal(404));
    // the lease of a line puts a token in front, which the stubs answer with themselves
    final var command = mock(
        io.camunda.client.api.command.ThrowErrorCommandStep1.ThrowErrorCommandStep2.class, Answers.RETURNS_SELF);
    when(command.send()).thenThrow(refusal(404));
    final var step1 = mock(io.camunda.client.api.command.ThrowErrorCommandStep1.class);
    when(step1.errorCode("REJECTED")).thenReturn(command);
    Mockito.doReturn(step1).when(jobClient).newThrowErrorCommand(4711L);

    taskHandler().handle(jobClient, taskJob());

    final var late = List
        .of(
            "RECEIVED_FROM_BPMS",
            "HANDED_BACK_TO_BPMS",
            "CALLING_BPMS",
            "BPMS_REFUSED",
            "OUTCOME_CAME_TOO_LATE");
    assertEquals(late, trail.steps());
    assertTrue(trail.lines().get(3).contains("HTTP 404"), trail.toString());

    trail.clear();
    theApplicationAnswers(WorkflowTaskOutcome.completed());
    theCompletionIsRefusedWith(refusal(409));
    taskHandler().handle(jobClient, taskJob());

    assertEquals(late, trail.steps());
    assertTrue(trail.lines().get(3).contains("HTTP 409"), trail.toString());

  }

  @Test
  @DisplayName("An answer which the cluster does not take at all is left to the client, and the trail says so")
  public void anAnswerIsLeftToTheClient() {

    theApplicationAnswers(WorkflowTaskOutcome.completed());
    theCompletionIsRefusedWith(refusal(400));

    assertThrows(RuntimeException.class, () -> taskHandler().handle(jobClient, taskJob()));

    assertTrue(
        trail
            .lines()
            .getLast()
            .startsWith(
                "HANDED_BACK_TO_BPMS: job 4711 could not be answered (HTTP 400), so the Camunda client fails it"),
        trail.toString());

  }

  @Test
  @DisplayName("A task cut off by a shutdown is left to its lock")
  public void aShutdownLeavesTheJobToItsLock() {

    theApplicationFails();
    drain.beginShutdown();

    taskHandler().handle(jobClient, taskJob());

    assertEquals(List.of("RECEIVED_FROM_BPMS", "JOB_LEFT_TO_ITS_LOCK"), trail.steps());

  }

  @Test
  @DisplayName("The end and the start of a workflow are followed like a task")
  public void theEndAndTheStartOfAWorkflow() {

    final var ended = mock(WorkflowEndedInvoker.class);
    final var endHandler = new Camunda8WorkflowEndedHandler(
        "c8", "test-module", "TestProcess", "id", ended, drain, null);
    final var answered = List
        .of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED");

    endHandler.handle(jobClient, job("end", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().getFirst().contains("action=WORKFLOW_ENDED"), trail.toString());
    assertTrue(trail.lines().getFirst().contains("(EXECUTION_LISTENER END, 3 retries)"), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

    trail.clear();
    Mockito.doThrow(new IllegalStateException(PERSONAL)).when(ended).workflowEnded(any(), any(), any());
    endHandler.handle(jobClient, job("end", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().get(1).contains("so the cluster raises an incident"), trail.toString());

    trail.clear();
    final var started = mock(BpmsInitiatedStartInvoker.class);
    when(started.startWorkflowByBpms(anyString(), anyString(), any()))
        .thenReturn(new BpmsInitiatedStartResult("42", "id", Map.of("id", "42"), true))
        .thenThrow(new IllegalStateException(PERSONAL));
    final var startHandler = new Camunda8BpmsInitiatedStartHandler(
        "c8", "test-module", "TestProcess", "Timer", BpmsStartTrigger.Kind.TIMER, null, started, drain, null);
    startHandler.handle(jobClient, job("start", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().getFirst().contains("action=WORKFLOW_STARTED_BY_BPMS"), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

    trail.clear();
    startHandler.handle(jobClient, job("start", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().get(1).contains("so the cluster raises an incident"), trail.toString());

  }

  @Test
  @DisplayName("The end and the start of a workflow which cannot be answered at all are left to the client")
  public void theEndAndTheStartWhichCannotBeAnswered() {

    when(jobClient.newCompleteCommand(4711L)).thenThrow(refusal(400));
    when(jobClient.newFailCommand(4711L)).thenThrow(refusal(400));

    final var endHandler = new Camunda8WorkflowEndedHandler(
        "c8", "test-module", "TestProcess", "id", mock(WorkflowEndedInvoker.class), drain, null);
    assertThrows(
        RuntimeException.class,
        () -> endHandler.handle(jobClient, job("end", JobKind.EXECUTION_LISTENER, ListenerEventType.END)));
    assertTrue(trail.lines().getLast().contains("so the Camunda client fails it"), trail.toString());

    trail.clear();
    final var startHandler = new Camunda8BpmsInitiatedStartHandler(
        "c8", "test-module", "TestProcess", "Timer", BpmsStartTrigger.Kind.TIMER, null, mock(
            BpmsInitiatedStartInvoker.class), drain, null);
    assertThrows(
        RuntimeException.class,
        () -> startHandler.handle(jobClient, job("start", JobKind.EXECUTION_LISTENER, ListenerEventType.END)));
    assertTrue(trail.lines().getLast().contains("so the Camunda client fails it"), trail.toString());

  }

  @Test
  @DisplayName("The listener of a user task names the user task and not the listener job as the task")
  public void aUserTaskListener() {

    theApplicationAnswers(WorkflowTaskOutcome.completed());
    final var job = job(
        Camunda8TaskWiring.TASKDEFINITION_USERTASK_ZEEBE
            + "approve",
        JobKind.TASK_LISTENER,
        ListenerEventType.CREATING);
    final var userTask = mock(io.camunda.client.api.response.UserTaskProperties.class);
    when(userTask.getUserTaskKey()).thenReturn(99L);
    when(job.getUserTask()).thenReturn(userTask);

    Camunda8UserTaskListenerHandler
        .builder()
        .adapterId("c8")
        .workflowModuleId("test-module")
        .workflowTaskInvoker(invoker)
        .drain(drain)
        .build()
        .handle(jobClient, job);

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());
    assertTrue(trail.lines().getFirst().contains("task.definition=approve, task.id=99"), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

  }

  @Test
  @DisplayName("A modelled listener is followed like a task, also when it fails")
  public void aModelledListener() {

    final var handler = Camunda8ModelledListenerHandler
        .builder()
        .adapterId("c8")
        .workflowModuleId("test-module")
        .workflowTaskInvoker(invoker)
        .drain(drain)
        .build();
    final var answered = List
        .of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED");
    theApplicationAnswers(WorkflowTaskOutcome.completed());
    handler.handle(jobClient, job("archive", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().getFirst().contains("task.definition=archive"), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

    trail.clear();
    theApplicationFails();
    handler.handle(jobClient, job("archive", JobKind.EXECUTION_LISTENER, ListenerEventType.END));

    assertEquals(answered, trail.steps());
    assertTrue(trail.lines().get(1).contains("2 retries left"), trail.toString());
    assertEveryLineAfterTheFirstNamesTheAggregate();

  }

  @Test
  @DisplayName("The listener of an extension which opens no context gets one")
  public void aListenerOfAnExtension() {

    final var job = job("extension", JobKind.EXECUTION_LISTENER, ListenerEventType.START);
    Camunda8ListenerJobs
        .completeOrFail(
            "c8", jobClient, job, drain, "extension listener", "extension", "TestProcess", () -> null, Map::of);

    assertEquals(
        List.of("RECEIVED_FROM_BPMS", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());

    when(jobClient.newCompleteCommand(4711L)).thenThrow(refusal(400));
    when(jobClient.newFailCommand(4711L)).thenThrow(refusal(400));
    assertThrows(
        RuntimeException.class,
        () -> Camunda8ListenerJobs
            .completeOrFail(
                "c8", jobClient, job, drain, "extension listener", "extension", "TestProcess",
                () -> Camunda8ListenerJobs.Failure.NO_RETRIES_LEFT, Map::of));
    assertTrue(trail.lines().getLast().contains("so the Camunda client fails it"), trail.toString());

  }

}
