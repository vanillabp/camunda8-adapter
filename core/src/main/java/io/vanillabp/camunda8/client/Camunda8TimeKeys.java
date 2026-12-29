package io.vanillabp.camunda8.client;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import io.vanillabp.camunda8.wiring.Camunda8JobTimeoutResolver;
import io.vanillabp.camunda8.wiring.Camunda8RetryBackoffResolver;
import io.vanillabp.integration.adapter.migration.config.IsoDuration;

/**
 * The keys of this adapter which hold a time, and what each of them accepts at its lower end.
 * Such a key takes an ISO-8601 duration only, such as <code>PT5S</code>, on every platform.
 * <p>
 * Spring Boot reads <code>1500</code> as milliseconds and Quarkus reads it as seconds, and each
 * of them has a short form of its own, such as <code>5s</code>. So both platform modules read
 * these keys as text and let {@link IsoDuration} of the platform check them before anything
 * converts them. The messages then use the same words as the keys of the platform, and one
 * restart shows every value to fix (see decision 113 in the repository's DECISIONS.md).
 * <p>
 * A key is known by its last step, because each of these names stands for one kind of time
 * wherever it is written: <code>job-timeout</code>, <code>retry-backoff</code> and the times of a
 * worker (<code>poll-interval</code>, <code>request-timeout</code>, <code>stream-timeout</code>,
 * <code>stream-inactivity-timeout</code>) at all four levels, <code>connect-timeout</code> and
 * <code>read-timeout</code> in the <code>auth</code> section, the others at the adapter level.
 * <code>connect-timeout</code> is the one name which stands at two places, in the
 * <code>auth</code> section and right in the adapter section. The two are for two different
 * connections, and they differ at their lower end, so {@link #LOWEST_IN_THE_ADAPTER_SECTION}
 * names the second one. A new key of this adapter which holds a time belongs into
 * {@link #LOWEST}, or the platforms let any form through.
 * <p>
 * The removed key <code>async-task-timeout</code> is not here. It is read only to end the start
 * with a message which names its new name.
 */
public final class Camunda8TimeKeys {

  /**
   * The last step of every key of this adapter which holds a time, and what it accepts at its
   * lower end. Where zero means something, the description of the key says what. Where it is not
   * allowed, neither the client nor the adapter can work with it: the client refuses a job
   * timeout, a stream timeout, a keep-alive and the timeouts of the authorization server which are
   * not positive, and a worker which polls at an interval of zero never sleeps.
   */
  private static final Map<String, IsoDuration.Lowest> LOWEST = Map
      .ofEntries(
          // all four levels
          Map.entry("job-timeout", IsoDuration.Lowest.ONE_MILLISECOND),
          // all four levels. Zero hands a failed job out again at once
          Map.entry("retry-backoff", IsoDuration.Lowest.ZERO),
          // a window of zero would renew the lock of an open task never
          Map.entry("async-task-lock-renewal", IsoDuration.Lowest.ONE_MILLISECOND),
          // zero closes the workers and the client without waiting
          Map.entry("shutdown-grace", IsoDuration.Lowest.ZERO),
          // zero switches the health check off
          Map.entry("health-timeout", IsoDuration.Lowest.ZERO),
          // zero lets the start fail on the first round it cannot make
          Map.entry("startup-wait", IsoDuration.Lowest.ZERO),
          // zero switches the waiting for the query API off
          Map.entry("workflow-visibility-timeout", IsoDuration.Lowest.ZERO),
          Map.entry("ended-workflow-visibility-timeout", IsoDuration.Lowest.ZERO),
          // the keys the adapter passes on to the client, the ones of a worker at all four levels
          Map.entry("poll-interval", IsoDuration.Lowest.ONE_MILLISECOND),
          // below one second the start warns, see Camunda8AdapterConfiguration#validateRequestTimeout
          Map.entry("request-timeout", IsoDuration.Lowest.ONE_MILLISECOND),
          Map.entry("stream-timeout", IsoDuration.Lowest.ONE_MILLISECOND),
          Map.entry("stream-inactivity-timeout", IsoDuration.Lowest.ONE_MILLISECOND),
          Map.entry("keep-alive", IsoDuration.Lowest.ONE_MILLISECOND),
          // the auth section
          Map.entry("connect-timeout", IsoDuration.Lowest.ONE_MILLISECOND),
          Map.entry("read-timeout", IsoDuration.Lowest.ONE_MILLISECOND));

  /**
   * What a key accepts at its lower end where it stands right in the adapter section and this
   * differs from {@link #LOWEST}. The connect timeout of the cluster connection may be zero,
   * which switches the limit off, as the client does it. The connect timeout of the token
   * request in the <code>auth</code> section may not.
   */
  private static final Map<String, IsoDuration.Lowest> LOWEST_IN_THE_ADAPTER_SECTION = Map
      .of("connect-timeout", IsoDuration.Lowest.ZERO);

  /**
   * The default of every key which has one of this adapter, by its last step. Only the adapter
   * section <code>vanillabp.adapters.&lt;id&gt;</code> has these defaults. At a workflow module,
   * a workflow or a task, a key takes the value of the wider level instead. The keys the adapter
   * passes on to the client are not here, because the client's default applies to them.
   */
  private static final Map<String, Duration> DEFAULTS_OF_THE_ADAPTER_SECTION = Map
      .ofEntries(
          Map.entry("job-timeout", Camunda8JobTimeoutResolver.DEFAULT_JOB_TIMEOUT),
          Map.entry("retry-backoff", Camunda8RetryBackoffResolver.DEFAULT_RETRY_BACKOFF),
          Map.entry("async-task-lock-renewal", Camunda8AdapterConfiguration.DEFAULT_ASYNC_TASK_LOCK_RENEWAL),
          Map.entry("shutdown-grace", Camunda8AdapterConfiguration.DEFAULT_SHUTDOWN_GRACE),
          Map.entry("health-timeout", Camunda8AdapterConfiguration.DEFAULT_HEALTH_TIMEOUT),
          Map.entry("startup-wait", Camunda8AdapterConfiguration.DEFAULT_STARTUP_WAIT),
          Map.entry("workflow-visibility-timeout", Camunda8AdapterConfiguration.DEFAULT_WORKFLOW_VISIBILITY_TIMEOUT),
          Map.entry("ended-workflow-visibility-timeout",
              Camunda8AdapterConfiguration.DEFAULT_ENDED_WORKFLOW_VISIBILITY_TIMEOUT),
          Map.entry("request-timeout", Camunda8AdapterConfiguration.DEFAULT_REQUEST_TIMEOUT));

  private static final String ADAPTER_SECTIONS = "vanillabp.adapters.";

  private Camunda8TimeKeys() {
    // static helper
  }

  /**
   * What a key of this adapter which holds a time accepts at its lower end, known by its last
   * step only. For <code>connect-timeout</code> this is the value of the <code>auth</code>
   * section, see {@link #lowestOf(String, String)}.
   *
   * @param lastStep The last step of the key in its dashed form, such as
   *          <code>job-timeout</code>
   * @return The lowest value, empty if no key of this adapter which holds a time ends this way
   */
  public static Optional<IsoDuration.Lowest> lowestOf(
      final String lastStep) {

    return Optional.ofNullable(LOWEST.get(lastStep));

  }

  /**
   * Checks the value of a key of this adapter which holds a time.
   *
   * @param key The full name of the key, as the developer writes it
   * @param lastStep The last step of the key in its dashed form
   * @param text The value as it was written, before any conversion
   * @return What is wrong, empty if the value is fine or the key holds no time
   */
  public static Optional<String> whatIsWrongWith(
      final String key,
      final String lastStep,
      final String text) {

    return lowestOf(key, lastStep)
        .flatMap(lowest -> IsoDuration.whatIsWrongWith(key, text, lowest, defaultOf(key, lastStep).orElse(null)));

  }

  /**
   * What a key of this adapter which holds a time accepts at its lower end, where it stands.
   *
   * @param key The full name of the key, as the developer writes it
   * @param lastStep The last step of the key in its dashed form
   * @return The lowest value, empty if the key holds no time
   */
  public static Optional<IsoDuration.Lowest> lowestOf(
      final String key,
      final String lastStep) {

    if (isInAnAdapterSection(key, lastStep) && LOWEST_IN_THE_ADAPTER_SECTION.containsKey(lastStep)) {
      return Optional.of(LOWEST_IN_THE_ADAPTER_SECTION.get(lastStep));
    }
    return lowestOf(lastStep);

  }

  /**
   * The value a key of this adapter which holds a time has when it is not written. The message
   * about an empty value names it.
   *
   * @param key The full name of the key, as the developer writes it
   * @param lastStep The last step of the key in its dashed form
   * @return The default, empty if the key takes the value of a wider level or the client's
   *         default
   */
  public static Optional<Duration> defaultOf(
      final String key,
      final String lastStep) {

    if (!isInAnAdapterSection(key, lastStep)) {
      return Optional.empty();
    }
    return Optional.ofNullable(DEFAULTS_OF_THE_ADAPTER_SECTION.get(lastStep));

  }

  /**
   * Whether the key stands right in <code>vanillabp.adapters.&lt;id&gt;</code>, and not in one
   * of its sections such as <code>auth</code>. An id which contains a dot is written in quotes.
   */
  private static boolean isInAnAdapterSection(
      final String key,
      final String lastStep) {

    if (!key.startsWith(ADAPTER_SECTIONS) || !key.endsWith("."
        + lastStep)) {
      return false;
    }
    final var id = key.substring(ADAPTER_SECTIONS.length(), key.length() - lastStep.length() - 1);
    return (id.startsWith("\"") && id.endsWith("\"") && (id.length() > 1)) || (!id.isEmpty() && !id.contains("."));

  }

}
