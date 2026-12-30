package io.vanillabp.camunda8.client;

import java.util.stream.Collectors;

import org.slf4j.helpers.MessageFormatter;

import io.camunda.client.api.command.FinalCommandStep;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.response.BroadcastSignalResponse;
import io.camunda.client.api.response.DeploymentEvent;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.client.api.response.PublishMessageResponse;
import io.camunda.client.api.search.response.ProcessInstance;
import io.camunda.client.api.search.response.SearchResponse;
import io.camunda.client.api.search.response.UserTask;
import io.camunda.client.api.worker.JobWorker;
import io.vanillabp.integration.spi.observability.BpmsStep;
import io.vanillabp.integration.spi.observability.DebugTrail;
import io.vanillabp.integration.spi.observability.LogContext;

/**
 * Writes the steps between this adapter and its cluster into the trail of an action
 * ({@link DebugTrail}).
 * <p>
 * Every command and every search goes through {@link #call}. So a call cannot be missing in the
 * trail, and {@code Camunda8EveryCallIsInTheTrailTest} keeps it that way. A call which is
 * repeated passes here once per attempt. What the client itself sends is not here: the polling
 * of the {@link JobWorker}s, and the one repetition its HTTP library makes after a 503.
 * <p>
 * A line names the command the way Camunda's documentation does, and ids and names. It never
 * holds a value of a variable or the message of an exception, because both may be personal
 * data. A failure is named by its code ({@link Camunda8Errors#kindOf(Throwable)}).
 */
public final class Camunda8Trail {

  /**
   * How many process instances an answer names. A search for one workflow finds one or a few.
   */
  private static final int INSTANCES_NAMED = 5;

  private Camunda8Trail() {
  }

  /**
   * Sends a request to the cluster, waits for the answer and writes both into the trail.
   *
   * @param <T> What the cluster answers with
   * @param request The request, ready to be sent
   * @param what The command, with <code>{}</code> for each name
   * @param names Ids and names only
   * @return The answer of the cluster
   */
  public static <T> T call(
      final FinalCommandStep<T> request,
      final String what,
      final Object... names) {

    final var called = calling(what, names);
    try {
      final var answer = request
          .send()
          .join();
      answered(called, answer);
      return answer;
    } catch (final RuntimeException e) {
      refused(called, e);
      throw e;
    }

  }

  /**
   * Notes that a request is about to be sent. It is for a caller which cannot use {@link #call},
   * because it has to give up waiting on its own.
   *
   * @param what The command, with <code>{}</code> for each name
   * @param names Ids and names only
   * @return How the lines about the answer name the call, <code>null</code> where nobody reads
   *         the trail
   */
  public static String calling(
      final String what,
      final Object... names) {

    if (!DebugTrail.isOn()) {
      return null;
    }
    final var called = MessageFormatter
        .arrayFormat(what, names)
        .getMessage();
    DebugTrail.step(BpmsStep.CALLING_BPMS, "{}", called);
    return called;

  }

  /**
   * Notes that the cluster accepted a request.
   *
   * @param called What {@link #calling} returned
   * @param answer What the cluster answered
   */
  public static void answered(
      final String called,
      final Object answer) {

    if (answer instanceof ProcessInstanceEvent started) {
      // from here on every line names the workflow by its id, this one included
      LogContext.add(LogContext.WORKFLOW_ID, String.valueOf(started.getProcessInstanceKey()));
    }
    if (DebugTrail.isOn()) {
      DebugTrail.step(BpmsStep.BPMS_ANSWERED, "{}: {}", called, describe(answer));
    }

  }

  /**
   * Notes that the cluster refused a request, or did not answer it.
   *
   * @param called What {@link #calling} returned
   * @param failure What the request ended with
   */
  public static void refused(
      final String called,
      final Throwable failure) {

    if (DebugTrail.isOn()) {
      DebugTrail.step(BpmsStep.BPMS_REFUSED, "{}: {}", called, Camunda8Errors.kindOf(failure));
    }

  }

  /**
   * Notes that a worker handed a job to this adapter.
   *
   * @param kind What kind of work it is, for example <code>task</code>
   * @param job The job
   */
  public static void received(
      final String kind,
      final ActivatedJob job) {

    if (DebugTrail.isOn()) {
      DebugTrail
          .step(
              BpmsStep.RECEIVED_FROM_BPMS,
              "{} job {} of type '{}' for element '{}' ({} {}, {} retries)",
              kind,
              job.getKey(),
              job.getType(),
              job.getElementId(),
              job.getKind(),
              job.getListenerEventType(),
              job.getRetries());
    }

  }

  /**
   * Notes that the work of a job failed, and what the cluster is going to do about it.
   *
   * @param job The job
   * @param failure What the work failed with
   * @param retriesLeft The retries which are left
   * @param retryBackoff How long the cluster waits before it hands the job out again,
   *          <code>null</code> where it does not wait
   */
  public static void handedBackAsFailed(
      final ActivatedJob job,
      final Throwable failure,
      final int retriesLeft,
      final Object retryBackoff) {

    if (retriesLeft > 0) {
      DebugTrail
          .step(
              BpmsStep.HANDED_BACK_TO_BPMS,
              "job {} failed with {}, {} retries left, the next one in {}",
              job.getKey(),
              failure.getClass().getName(),
              retriesLeft,
              retryBackoff == null
                  ? "no time"
                  : retryBackoff);
      return;
    }
    DebugTrail
        .step(
            BpmsStep.HANDED_BACK_TO_BPMS,
            "job {} failed with {}, no retries left, so the cluster raises an incident",
            job.getKey(),
            failure.getClass().getName());

  }

  /**
   * Notes that a failure leaves the handler of a job. That happens where the cluster takes
   * neither the outcome nor the failure of the job. The client then fails the job itself, with
   * one retry less, and that command does not pass this class.
   *
   * @param job The job
   * @param failure What leaves the handler
   */
  public static void leftToTheClient(
      final ActivatedJob job,
      final Throwable failure) {

    DebugTrail
        .step(
            BpmsStep.HANDED_BACK_TO_BPMS,
            "job {} could not be answered ({}), so the Camunda client fails it with one retry less",
            job.getKey(),
            Camunda8Errors.kindOf(failure));

  }

  /**
   * What the answer is about, by its ids.
   */
  private static String describe(
      final Object answer) {

    return switch (answer) {
      case ProcessInstanceEvent started -> "process instance %d in version %d"
          .formatted(started.getProcessInstanceKey(), started.getVersion());
      case PublishMessageResponse published -> "message %d".formatted(published.getMessageKey());
      case BroadcastSignalResponse sent -> "signal %d".formatted(sent.getKey());
      case DeploymentEvent deployed -> "deployment %d".formatted(deployed.getKey());
      case ProcessInstance instance -> "process instance %d is %s"
          .formatted(instance.getProcessInstanceKey(), instance.getState());
      case UserTask task -> "user task %d is %s".formatted(task.getUserTaskKey(), task.getState());
      case SearchResponse<?> found -> describe(found);
      case null, default -> "accepted";
    };

  }

  private static String describe(
      final SearchResponse<?> found) {

    final var items = found.items();
    if ((items == null) || items.isEmpty()) {
      return "nothing found";
    }
    if (!(items.getFirst() instanceof ProcessInstance)) {
      return "%d found".formatted(items.size());
    }
    return "%d found, process instance(s) %s%s"
        .formatted(
            items.size(),
            items
                .stream()
                .limit(INSTANCES_NAMED)
                .map(ProcessInstance.class::cast)
                .map(instance -> "%d (%s)".formatted(instance.getProcessInstanceKey(), instance.getState()))
                .collect(Collectors.joining(", ")),
            items.size() > INSTANCES_NAMED
                ? ", ..."
                : "");

  }

}
