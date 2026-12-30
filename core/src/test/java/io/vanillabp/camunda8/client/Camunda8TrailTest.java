package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Answers;
import org.slf4j.MDC;

import ch.qos.logback.classic.Level;
import io.camunda.client.api.CamundaFuture;
import io.camunda.client.api.command.ClientException;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.client.api.command.ClientStatusException;
import io.camunda.client.api.command.FinalCommandStep;
import io.camunda.client.api.response.BroadcastSignalResponse;
import io.camunda.client.api.response.DeploymentEvent;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.client.api.response.PublishMessageResponse;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.camunda.client.api.search.enums.UserTaskState;
import io.camunda.client.api.search.response.Job;
import io.camunda.client.api.search.response.ProcessInstance;
import io.camunda.client.api.search.response.SearchResponse;
import io.camunda.client.api.search.response.UserTask;
import io.grpc.Status;
import io.vanillabp.integration.spi.observability.LogContext;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What a call of the cluster looks like in the trail. The words of the cluster and of an
 * exception must not get into it, because they may repeat what the request carried.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TrailTest {

  @RegisterExtension
  private final TrailRecorder trail = new TrailRecorder();

  @SuppressWarnings("unchecked")
  private static <T> FinalCommandStep<T> requestAnsweredWith(
      final T answer) {

    final FinalCommandStep<T> request = mock(FinalCommandStep.class, Answers.RETURNS_SELF);
    final CamundaFuture<T> future = mock(CamundaFuture.class);
    when(request.send()).thenReturn(future);
    when(future.join()).thenReturn(answer);
    when(future.join(anyLong(), org.mockito.ArgumentMatchers.any(TimeUnit.class))).thenReturn(answer);
    return request;

  }

  @SuppressWarnings("unchecked")
  private static FinalCommandStep<Object> requestRefusedWith(
      final RuntimeException failure) {

    final FinalCommandStep<Object> request = mock(FinalCommandStep.class, Answers.RETURNS_SELF);
    when(request.send()).thenThrow(failure);
    return request;

  }

  private String answerTo(
      final Object answer) {

    trail.clear();
    assertSame(answer, Camunda8Trail.call(requestAnsweredWith(answer), "Ask about '{}'", "x"));
    assertEquals(List.of("CALLING_BPMS", "BPMS_ANSWERED"), trail.steps());
    assertTrue(trail.lines().getFirst().startsWith("CALLING_BPMS: Ask about 'x' ["), trail.toString());
    final var line = trail.lines().getLast();
    final var start = "BPMS_ANSWERED: Ask about 'x': ";
    assertTrue(line.startsWith(start), line);
    return line.substring(start.length(), line.lastIndexOf(" ["));

  }

  private static ProcessInstance instance(
      final long key) {

    final var instance = mock(ProcessInstance.class);
    when(instance.getProcessInstanceKey()).thenReturn(key);
    when(instance.getState()).thenReturn(ProcessInstanceState.ACTIVE);
    return instance;

  }

  @SuppressWarnings("unchecked")
  private static <T> SearchResponse<T> found(
      final List<T> items) {

    final SearchResponse<T> response = mock(SearchResponse.class);
    when(response.items()).thenReturn(items);
    return response;

  }

  @Test
  @DisplayName("The answer of the cluster is named by its ids")
  public void theAnswerIsNamedByItsIds() {

    assertEquals("accepted", answerTo(null));
    assertEquals("accepted", answerTo("<bpmn>the model</bpmn>"));

    final var published = mock(PublishMessageResponse.class);
    when(published.getMessageKey()).thenReturn(12L);
    assertEquals("message 12", answerTo(published));

    final var sent = mock(BroadcastSignalResponse.class);
    when(sent.getKey()).thenReturn(13L);
    assertEquals("signal 13", answerTo(sent));

    final var deployed = mock(DeploymentEvent.class);
    when(deployed.getKey()).thenReturn(14L);
    assertEquals("deployment 14", answerTo(deployed));

    assertEquals("process instance 15 is ACTIVE", answerTo(instance(15)));

    final var task = mock(UserTask.class);
    when(task.getUserTaskKey()).thenReturn(16L);
    when(task.getState()).thenReturn(UserTaskState.CREATED);
    assertEquals("user task 16 is CREATED", answerTo(task));

  }

  @Test
  @DisplayName("A search says how much it found, and names the process instances")
  public void aSearchSaysWhatItFound() {

    assertEquals("nothing found", answerTo(found(List.of())));
    assertEquals("nothing found", answerTo(found(null)));
    assertEquals("2 found", answerTo(found(List.of(mock(Job.class), mock(Job.class)))));
    assertEquals(
        "1 found, process instance(s) 17 (ACTIVE)",
        answerTo(found(List.of(instance(17)))));
    final var many = answerTo(found(IntStream.range(0, 7).mapToObj(Camunda8TrailTest::instance).toList()));
    assertTrue(many.startsWith("7 found, process instance(s) 0 (ACTIVE), 1 (ACTIVE)"), many);
    assertTrue(many.endsWith("4 (ACTIVE), ..."), many);

  }

  @Test
  @DisplayName("The line about a started workflow names the workflow, and so does every line after it")
  public void aStartedWorkflowIsInTheContext() {

    final var started = mock(ProcessInstanceEvent.class);
    when(started.getProcessInstanceKey()).thenReturn(4711L);
    when(started.getVersion()).thenReturn(3);

    try (var ignored = LogContext.open("START_WORKFLOW", "module", "Process", "42")) {
      assertEquals("process instance 4711 in version 3", answerTo(started));
      assertFalse(trail.lines().getFirst().contains("workflow.id="), trail.toString());
      assertTrue(trail.lines().getLast().contains("workflow.id=4711"), trail.toString());
      assertEquals("4711", MDC.get(LogContext.WORKFLOW_ID));
    }
    assertNull(MDC.get(LogContext.WORKFLOW_ID));

  }

  private String refusalOf(
      final RuntimeException failure) {

    trail.clear();
    assertSame(
        failure,
        assertThrows(
            RuntimeException.class,
            () -> Camunda8Trail.call(requestRefusedWith(failure), "CompleteJob {}", 5)));
    assertEquals(List.of("CALLING_BPMS", "BPMS_REFUSED"), trail.steps());
    final var line = trail.lines().getLast();
    assertFalse(line.contains("Jane Doe"), "the words of a failure may hold personal data: "
        + line);
    return line;

  }

  @Test
  @DisplayName("A refusal is named by its code, and never by its words")
  public void aRefusalIsNamedByItsCode() {

    assertTrue(
        refusalOf(new ClientHttpException("no job for Jane Doe", 404, "Jane Doe"))
            .startsWith("BPMS_REFUSED: CompleteJob 5: HTTP 404 ["));
    assertTrue(
        refusalOf(
            new ClientException(
                new ClientStatusException(Status.UNAVAILABLE.withDescription("Jane Doe"), null)))
            .startsWith("BPMS_REFUSED: CompleteJob 5: gRPC UNAVAILABLE ["));
    assertTrue(
        refusalOf(new ClientException("Jane Doe", new ConnectException("Jane Doe")))
            .contains("ClientException caused by java.net.ConnectException"));
    assertTrue(
        refusalOf(new IllegalStateException("Jane Doe"))
            .startsWith("BPMS_REFUSED: CompleteJob 5: java.lang.IllegalStateException ["));

  }

  @Test
  @DisplayName("A request with a limit of its own is in the trail as well")
  public void aRequestWithALimitOfItsOwn() {

    Camunda8BoundedRequest.answerWithin(requestAnsweredWith("answer"), Duration.ofSeconds(1), "GetTheIdentity");
    assertThrows(
        RuntimeException.class,
        () -> Camunda8BoundedRequest
            .answerWithin(
                requestRefusedWith(new ClientHttpException("no", 503, "busy")), Duration
                    .ofSeconds(1),
                "GetTheIdentity"));

    assertEquals(
        List.of("CALLING_BPMS", "BPMS_ANSWERED", "CALLING_BPMS", "BPMS_REFUSED"),
        trail.steps());

  }

  @Test
  @DisplayName("Where nobody reads the trail, nothing is written and nothing is built")
  public void withoutAReaderNothingIsBuilt() {

    trail.level(Level.INFO);
    final var named = mock(Object.class);
    when(named.toString()).thenThrow(new AssertionError("a name was built for a line nobody reads"));

    assertEquals("answer", Camunda8Trail.call(requestAnsweredWith("answer"), "Ask {}", named));
    assertThrows(
        IllegalStateException.class,
        () -> Camunda8Trail.call(requestRefusedWith(new IllegalStateException()), "Ask {}", named));

    assertEquals(List.of(), trail.lines());

  }

  @Test
  @DisplayName("Every attempt of a command which is repeated is in the trail")
  public void everyAttemptIsInTheTrail() {

    final var busy = new ClientHttpException("busy", 503, "busy");
    final var attempts = new java.util.concurrent.atomic.AtomicInteger();
    Camunda8CommandRetry
        .send(
            "c8",
            "completion",
            4711L,
            "someTask",
            System.currentTimeMillis() + 60_000,
            () -> false,
            () -> Camunda8Trail
                .call(
                    attempts.incrementAndGet() < 3
                        ? requestRefusedWith(busy)
                        : requestAnsweredWith("done"),
                    "CompleteJob {}",
                    4711L));

    assertEquals(
        List
            .of(
                "CALLING_BPMS",
                "BPMS_REFUSED",
                "REPEATING_CALL",
                "CALLING_BPMS",
                "BPMS_REFUSED",
                "REPEATING_CALL",
                "CALLING_BPMS",
                "BPMS_ANSWERED"),
        trail.steps());
    assertTrue(trail.lines().get(2).startsWith("REPEATING_CALL: the completion of job 4711, attempt 2 in "));

    trail.clear();
    attempts.set(0);
    Camunda8CommandRetry
        .sendWhileTheClusterIsBusy(
            "c8",
            "pre-commit check of task '4711'",
            () -> Camunda8Trail
                .call(
                    attempts.incrementAndGet() < 2
                        ? requestRefusedWith(busy)
                        : requestAnsweredWith("done"),
                    "UpdateJobTimeout as a probe of job {}",
                    4711L));
    assertEquals(
        List.of("CALLING_BPMS", "BPMS_REFUSED", "REPEATING_CALL", "CALLING_BPMS", "BPMS_ANSWERED"),
        trail.steps());

  }

  @Test
  @DisplayName("Work which runs later gets the context of the call which asked for it")
  public void workWhichRunsLaterKeepsItsContext() {

    final java.util.function.Supplier<LogContext> context;
    try (var call = LogContext.open("COMPLETE_TASK", "module", "Process", "42")) {
      call.with(LogContext.ADAPTER, "c8").with(LogContext.TASK_ID, "4711");
      context = Camunda8LogContext.ofThisMoment();
    }

    try (var delivery = LogContext.open("TASK_DELIVERY", "module", "OtherProcess", "43")) {
      try (var ignored = context.get()) {
        Camunda8Trail.call(requestAnsweredWith("x"), "Check");
        assertTrue(
            trail
                .lines()
                .getFirst()
                .endsWith(
                    "[action=COMPLETE_TASK, adapter=c8, workflow.module=module, bpmn.process=Process, "
                        + "workflow.aggregate.id=42, task.id=4711]"),
            trail.toString());
      }
      assertEquals("43", MDC.get(LogContext.WORKFLOW_AGGREGATE_ID));
    }

  }

  @Test
  @DisplayName("A call which belongs to no action still names its adapter")
  public void aCallWithoutAnActionNamesItsAdapter() {

    try (var ignored = Camunda8LogContext.unlessThereIsOne("c8", "module", "Process", 42)) {
      Camunda8Trail.call(requestAnsweredWith("x"), "Ask");
      assertNull(
          Camunda8LogContext.unlessThereIsOne("other", null, null, null),
          "a context which is open says more than this one could");
    }

    assertTrue(
        trail
            .lines()
            .getFirst()
            .endsWith("[adapter=c8, workflow.module=module, bpmn.process=Process, workflow.aggregate.id=42]"),
        trail.toString());
    assertNull(MDC.get(LogContext.ADAPTER));

  }

}
