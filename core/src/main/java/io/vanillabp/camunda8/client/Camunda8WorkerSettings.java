package io.vanillabp.camunda8.client;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The settings of ONE worker, after the levels of the configuration were put together. For each
 * setting the most specific level wins (task &gt; workflow &gt; workflow module &gt; adapter).
 * Each value knows the key it comes from, so a message can name it.
 * <p>
 * A setting is empty where no level says anything. Then the default of the client applies, and an
 * environment variable of the client may have changed that default.
 *
 * @param maxJobsActive How many jobs the worker may hold at the same time
 * @param pollInterval How long the worker waits between two activation requests
 * @param requestTimeout How long an activation request waits at the cluster
 * @param streamEnabled Whether the cluster pushes jobs to the worker
 * @param streamTimeout How long a job stream stays open before the client opens it again
 * @param streamInactivityTimeout How long a job stream may bring no job before the client opens
 *          it again
 * @param jobLease Whether the worker leases its activations
 * @param name The worker name which Operate shows next to a job
 */
public record Camunda8WorkerSettings(
                                     Optional<Value<Integer>> maxJobsActive,
                                     Optional<Value<Duration>> pollInterval,
                                     Optional<Value<Duration>> requestTimeout,
                                     Optional<Value<Boolean>> streamEnabled,
                                     Optional<Value<Duration>> streamTimeout,
                                     Optional<Value<Duration>> streamInactivityTimeout,
                                     Optional<Value<Camunda8AdapterConfiguration.JobLease>> jobLease,
                                     Optional<Value<String>> name) {

  /**
   * How long the client keeps a job stream open where no <code>stream-timeout</code> is set. It
   * is the client's own default on every release line.
   */
  public static final Duration DEFAULT_STREAM_TIMEOUT = Duration.ofHours(8);

  /**
   * One resolved value.
   *
   * @param value The value
   * @param level The level it was found at
   * @param key The full key it was read from
   * @param <T> The type of the value
   */
  public record Value<T>(
                         T value,
                         Camunda8WorkerKeys.Level level,
                         String key) {

    /**
     * Whether a level below the adapter set the value. What the adapter level says is already
     * the default of the client, so only such a value is set on the worker.
     *
     * @return Whether the worker differs from its adapter here
     */
    public boolean belowTheAdapter() {

      return level != Camunda8WorkerKeys.Level.ADAPTER;

    }

  }

  /**
   * Puts the levels together. Each setting takes the first level which says something about it.
   *
   * @param mostSpecificFirst The levels which apply to the worker, the most specific one first
   * @return The settings of the worker
   */
  public static Camunda8WorkerSettings resolve(
      final List<Camunda8WorkerKeys> mostSpecificFirst) {

    return new Camunda8WorkerSettings(
        first(mostSpecificFirst, Camunda8WorkerKeys.MAX_JOBS_ACTIVE, Camunda8WorkerKeys::maxJobsActive), first(
            mostSpecificFirst, Camunda8WorkerKeys.POLL_INTERVAL, Camunda8WorkerKeys::pollInterval), first(
                mostSpecificFirst, Camunda8WorkerKeys.REQUEST_TIMEOUT, Camunda8WorkerKeys::requestTimeout), first(
                    mostSpecificFirst, Camunda8WorkerKeys.STREAM_ENABLED, Camunda8WorkerKeys::streamEnabled), first(
                        mostSpecificFirst, Camunda8WorkerKeys.STREAM_TIMEOUT, Camunda8WorkerKeys::streamTimeout), first(
                            mostSpecificFirst, Camunda8WorkerKeys.STREAM_INACTIVITY_TIMEOUT,
                            Camunda8WorkerKeys::streamInactivityTimeout), first(
                                mostSpecificFirst, Camunda8WorkerKeys.JOB_LEASE, Camunda8WorkerKeys::jobLease), first(
                                    mostSpecificFirst, Camunda8WorkerKeys.NAME, keys -> hasText(keys.name())
                                        ? keys.name()
                                        : null));

  }

  /**
   * The settings of a worker which nothing below the adapter level says anything about.
   *
   * @param adapterId The adapter ID
   * @param configuration The configuration of that adapter id
   * @return The settings of the adapter level
   */
  public static Camunda8WorkerSettings ofTheAdapter(
      final String adapterId,
      final Camunda8AdapterConfiguration configuration) {

    return resolve(List.of(configuration.workerKeys(adapterId)));

  }

  private static <T> Optional<Value<T>> first(
      final List<Camunda8WorkerKeys> mostSpecificFirst,
      final String lastStep,
      final Function<Camunda8WorkerKeys, T> read) {

    for (final var keys : mostSpecificFirst) {
      final var value = read.apply(keys);
      if (value != null) {
        return Optional.of(new Value<>(value, keys.level(), keys.keyOf(lastStep)));
      }
    }
    return Optional.empty();

  }

  /**
   * Whether the worker leases its activations. It is <code>false</code> wherever the release
   * line has no lease, whatever is configured.
   *
   * @return Whether to lease
   */
  public boolean leasesItsJobs() {

    return Camunda8JobLease.supportedByThisLine() && jobLease
        .filter(lease -> lease.value() == Camunda8AdapterConfiguration.JobLease.USE)
        .isPresent();

  }

  /**
   * Where these settings differ from the ones of another element which the same worker serves.
   * One worker serves a job type, so it can have only one value per setting.
   *
   * @param other The settings of the other element
   * @return One line per setting which differs, naming both values and where they come from. It
   *         is empty where one worker can serve both
   */
  public List<String> differencesTo(
      final Camunda8WorkerSettings other) {

    final var differences = new ArrayList<String>();
    compare(differences, Camunda8WorkerKeys.MAX_JOBS_ACTIVE, maxJobsActive, other.maxJobsActive);
    compare(differences, Camunda8WorkerKeys.POLL_INTERVAL, pollInterval, other.pollInterval);
    compare(differences, Camunda8WorkerKeys.REQUEST_TIMEOUT, requestTimeout, other.requestTimeout);
    compare(differences, Camunda8WorkerKeys.STREAM_ENABLED, streamEnabled, other.streamEnabled);
    compare(differences, Camunda8WorkerKeys.STREAM_TIMEOUT, streamTimeout, other.streamTimeout);
    compare(
        differences, Camunda8WorkerKeys.STREAM_INACTIVITY_TIMEOUT, streamInactivityTimeout,
        other.streamInactivityTimeout);
    compare(differences, Camunda8WorkerKeys.JOB_LEASE, jobLease, other.jobLease);
    compare(differences, Camunda8WorkerKeys.NAME, name, other.name);
    return differences;

  }

  private static <T> void compare(
      final List<String> differences,
      final String lastStep,
      final Optional<Value<T>> one,
      final Optional<Value<T>> other) {

    if (Objects.equals(one.map(Value::value), other.map(Value::value))) {
      return;
    }
    differences.add("  - '%s': %s, but %s".formatted(lastStep, describe(one), describe(other)));

  }

  private static <T> String describe(
      final Optional<Value<T>> value) {

    return value
        .map(found -> "%s from '%s'".formatted(asWritten(found.value()), found.key()))
        .orElse("not set at any level, so the default applies");

  }

  private static String asWritten(
      final Object value) {

    return value instanceof Camunda8AdapterConfiguration.JobLease lease
        ? Camunda8AdapterConfiguration.valueOf(lease)
        : String.valueOf(value);

  }

  /**
   * Checks that a stream which brings no job is opened again before its
   * <code>stream-timeout</code> ends it. An inactivity timeout which is not shorter never fires,
   * so it would change nothing. The check runs on every release line, so a configuration which
   * starts on one line starts on every line.
   *
   * @param jobType The job type of the worker, for the message
   * @throws IllegalStateException If the inactivity timeout is not shorter. The message names both
   *           keys, and with them the levels the values come from
   */
  public void refuseAnInactivityTimeoutWhichNeverFires(
      final String jobType) {

    if (streamInactivityTimeout.isEmpty()) {
      return;
    }
    final var inactivity = streamInactivityTimeout.get();
    final var timeout = streamTimeout
        .map(Value::value)
        .orElse(DEFAULT_STREAM_TIMEOUT);
    if (inactivity.value().compareTo(timeout) < 0) {
      return;
    }
    throw new IllegalStateException(
        """
            The worker for job type '%s' has '%s: %s', which is not shorter than its stream timeout: \
            %s. The stream timeout then always ends a stream first, so the inactivity timeout never \
            does anything. Write a shorter inactivity timeout, or a longer 'stream-timeout'."""
            .formatted(
                jobType,
                inactivity.key(),
                inactivity.value(),
                streamTimeout
                    .map(value -> "'%s: %s'".formatted(value.key(), value.value()))
                    .orElse("no level sets 'stream-timeout', so the client's default of %s applies"
                        .formatted(DEFAULT_STREAM_TIMEOUT))));

  }

  private static boolean hasText(
      final String value) {

    return (value != null) && !value.isBlank();

  }

}
