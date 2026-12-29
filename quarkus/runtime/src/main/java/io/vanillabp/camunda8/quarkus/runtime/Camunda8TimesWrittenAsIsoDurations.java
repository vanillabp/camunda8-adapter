package io.vanillabp.camunda8.quarkus.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;

import io.smallrye.config.SmallRyeConfig;
import io.vanillabp.camunda8.client.Camunda8TimeKeys;
import io.vanillabp.integration.adapter.migration.config.IsoDuration;

/**
 * Checks the keys of this adapter which hold a time, before anybody reads them as durations.
 * <p>
 * SmallRye would read <code>1500</code> as seconds, while Spring Boot reads it as milliseconds,
 * and each of them has a short form of its own, such as <code>5s</code>. So
 * {@link VanillaBpCamunda8Properties} binds these keys as text, SmallRye converts nothing, and
 * this class lets {@link IsoDuration} check every one of them, at every level the overlay binds.
 * All wrong values end the start in one message (see decision 113 in the repository's
 * DECISIONS.md).
 * <p>
 * It walks the mapping, not the names of the configuration. So a value which an environment
 * variable sets is checked as well, and the key in the message is the one SmallRye bound.
 */
final class Camunda8TimesWrittenAsIsoDurations {

  private static final String PREFIX = "vanillabp";

  private final List<String> problems = new ArrayList<>();

  private final UnaryOperator<String> writtenValueOf;

  private Camunda8TimesWrittenAsIsoDurations(
      final UnaryOperator<String> writtenValueOf) {

    this.writtenValueOf = writtenValueOf;

  }

  /**
   * Ends the start if a key of this adapter which holds a time is empty or not written as an
   * ISO-8601 duration.
   * <p>
   * SmallRye drops an empty value: the mapping holds an empty Optional, as if the key were not
   * written, and the default would win without a word. Spring Boot hands the empty text over,
   * and the start ends. So for a key which the mapping holds no text for, this check asks the
   * configuration for the value as it was written. An empty value in a properties file, in a
   * YAML file (<code>key: ""</code>) and in an environment variable is seen that way. A YAML
   * key without any value (<code>key:</code>) is no value to SmallRye at all, so it counts as
   * not written.
   *
   * @param overlay What SmallRye bound below <code>vanillabp</code> for this adapter
   * @param config The configuration which bound it
   * @throws IllegalStateException Naming every such key and what to write instead
   */
  static void check(
      final VanillaBpCamunda8Properties overlay,
      final SmallRyeConfig config) {

    if (overlay == null) {
      return;
    }
    final var check = new Camunda8TimesWrittenAsIsoDurations(key -> config
        .getConfigValue(key)
        .getRawValue());
    eachOf(PREFIX
        + ".adapters", overlay.adapters(), check::adapter);
    eachOf(PREFIX
        + ".workflow-modules", overlay.workflowModules(), check::workflowModule);
    if (!check.problems.isEmpty()) {
      throw IsoDuration.refusal(check.problems);
    }

  }

  private void adapter(
      final String key,
      final VanillaBpCamunda8Properties.Camunda8AdapterKeys adapter) {

    time(key, "job-timeout", adapter.jobTimeout());
    time(key, "retry-backoff", adapter.retryBackoff());
    time(key, "async-task-lock-renewal", adapter.asyncTaskLockRenewal());
    time(key, "shutdown-grace", adapter.shutdownGrace());
    time(key, "health-timeout", adapter.healthTimeout());
    time(key, "startup-wait", adapter.startupWait());
    time(key, "workflow-visibility-timeout", adapter.workflowVisibilityTimeout());
    time(key, "ended-workflow-visibility-timeout", adapter.endedWorkflowVisibilityTimeout());
    timesOfAWorker(key, adapter);
    time(key, "keep-alive", adapter.keepAlive());
    time(key, "connect-timeout", adapter.connectTimeout());
    final var auth = adapter.auth();
    if (auth != null) {
      final var section = key
          + ".auth";
      time(section, "connect-timeout", auth.connectTimeout());
      time(section, "read-timeout", auth.readTimeout());
    }

  }

  private void workflowModule(
      final String key,
      final VanillaBpCamunda8Properties.ModuleOverlay module) {

    scopedKeys(key, module.adapters());
    eachOf(key
        + ".workflows", module.workflows(),
        (
            workflowKey,
            workflow) -> {
          scopedKeys(workflowKey, workflow.adapters());
          eachOf(workflowKey
              + ".tasks", workflow.tasks(),
              (
                  taskKey,
                  task) -> scopedKeys(taskKey, task.adapters()));
        });

  }

  private void scopedKeys(
      final String key,
      final Map<String, ? extends VanillaBpCamunda8Properties.Camunda8ScopedKeys> adapters) {

    eachOf(key
        + ".adapters", adapters,
        (
            adapterKey,
            adapter) -> {
          time(adapterKey, "job-timeout", adapter.jobTimeout());
          time(adapterKey, "retry-backoff", adapter.retryBackoff());
          timesOfAWorker(adapterKey, adapter);
        });

  }

  private void timesOfAWorker(
      final String key,
      final VanillaBpCamunda8Properties.WorkerKeys worker) {

    time(key, "poll-interval", worker.pollInterval());
    time(key, "request-timeout", worker.requestTimeout());
    time(key, "stream-timeout", worker.streamTimeout());
    time(key, "stream-inactivity-timeout", worker.streamInactivityTimeout());

  }

  private void time(
      final String section,
      final String lastStep,
      final Optional<String> text) {

    final var key = "%s.%s".formatted(section, lastStep);
    final var written = (text != null) && text.isPresent()
        ? text.get()
        : writtenValueOf.apply(key);
    if (written == null) {
      return;
    }
    Camunda8TimeKeys
        .whatIsWrongWith(key, lastStep, written)
        .ifPresent(problems::add);

  }

  /**
   * Walks the entries of a map of sections. A key of the map which contains a dot is written in
   * quotes, the way SmallRye expects it in a configuration file.
   */
  private static <S> void eachOf(
      final String key,
      final Map<String, S> sections,
      final BiConsumer<String, S> onEach) {

    if (sections == null) {
      return;
    }
    sections.forEach((
        name,
        section) -> {
      if (section != null) {
        onEach.accept("%s.%s".formatted(key, name.contains(".")
            ? "\"%s\"".formatted(name)
            : name), section);
      }
    });

  }

}
