package io.vanillabp.camunda8.springboot.client;

import java.time.Duration;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindHandlerAdvisor;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8WorkerSettings;
import io.vanillabp.integration.processservice.SpringBootMigrationAdapterAutoConfiguration;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * Every setting of a worker is read at the adapter, at a workflow module, at a workflow and at a
 * task, and the most specific value wins. The Quarkus counterpart is in
 * {@code Camunda8JobTimeoutOverlayTest}. None of these tests needs a cluster.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8WorkerSettingsLevelsTest {

  private static ApplicationContextRunner adapterContext(
      final String... properties) {

    return new ApplicationContextRunner()
        .withPropertyValues(
            "spring.config.location=classpath:empty-adapter-section/application.yaml",
            "vanillabp.adapters.c8.type=camunda8",
            "vanillabp.adapters.c8.rest-address=http://localhost:65535",
            "vanillabp.adapters.c8.job-lease=do-not-use")
        .withPropertyValues(properties)
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withBean(
            "vanillaBpEmptySectionsKeepTheirKeys",
            ConfigurationPropertiesBindHandlerAdvisor.class,
            SpringBootMigrationAdapterAutoConfiguration::vanillaBpEmptySectionsKeepTheirKeys)
        .withConfiguration(AutoConfigurations.of(Camunda8ClientAutoConfiguration.class));

  }

  @Test
  @DisplayName("every worker setting resolves through all four levels")
  public void everyWorkerSettingResolvesThroughAllFourLevels() {

    adapterContext(
        "vanillabp.adapters.c8.max-jobs-active=24",
        "vanillabp.adapters.c8.poll-interval=PT0.25S",
        "vanillabp.adapters.c8.request-timeout=PT20S",
        "vanillabp.adapters.c8.stream-enabled=true",
        "vanillabp.adapters.c8.stream-timeout=PT30M",
        "vanillabp.adapters.c8.stream-inactivity-timeout=PT4M",
        "vanillabp.adapters.c8.job-lease=use",
        "vanillabp.adapters.c8.name=of-the-adapter",
        "vanillabp.workflow-modules.loans.adapters.c8.max-jobs-active=3",
        "vanillabp.workflow-modules.loans.adapters.c8.poll-interval=PT3S",
        "vanillabp.workflow-modules.loans.adapters.c8.request-timeout=PT13S",
        "vanillabp.workflow-modules.loans.adapters.c8.stream-enabled=false",
        "vanillabp.workflow-modules.loans.adapters.c8.stream-timeout=PT3H",
        "vanillabp.workflow-modules.loans.adapters.c8.stream-inactivity-timeout=PT3M",
        "vanillabp.workflow-modules.loans.adapters.c8.job-lease=do-not-use",
        "vanillabp.workflow-modules.loans.adapters.c8.name=of-the-module",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.max-jobs-active=2",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.poll-interval=PT2S",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.request-timeout=PT12S",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.stream-enabled=true",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.stream-timeout=PT2H",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.stream-inactivity-timeout=PT2M",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.job-lease=use",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.name=of-the-workflow",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.max-jobs-active=1",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.poll-interval=PT1S",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.request-timeout=PT11S",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.stream-enabled=false",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.stream-timeout=PT1H",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.stream-inactivity-timeout=PT1M",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.job-lease=do-not-use",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.name=of-the-task")
        .run(context -> {

          Assertions.assertNull(context.getStartupFailure(), "context should start");
          final var overlay = context.getBean(VanillaBpCamunda8Properties.class);
          assertWorker(
              overlay.workerSettingsFor("loans", "Loan", "check", "c8"), 1, Duration.ofMillis(1000),
              Duration.ofSeconds(11), false, Duration.ofMinutes(60), Duration.ofMinutes(1),
              Camunda8AdapterConfiguration.JobLease.DO_NOT_USE, "of-the-task");
          assertWorker(
              overlay.workerSettingsFor("loans", "Loan", "other", "c8"), 2, Duration.ofMillis(2000),
              Duration.ofSeconds(12), true, Duration.ofMinutes(120), Duration.ofMinutes(2),
              Camunda8AdapterConfiguration.JobLease.USE, "of-the-workflow");
          // a worker which serves no task reads the workflow level
          assertWorker(
              overlay.workerSettingsFor("loans", "Loan", null, "c8"), 2, Duration.ofMillis(2000),
              Duration.ofSeconds(12), true, Duration.ofMinutes(120), Duration.ofMinutes(2),
              Camunda8AdapterConfiguration.JobLease.USE, "of-the-workflow");
          assertWorker(
              overlay.workerSettingsFor("loans", "Other", "any", "c8"), 3, Duration.ofMillis(3000),
              Duration.ofSeconds(13), false, Duration.ofMinutes(180), Duration.ofMinutes(3),
              Camunda8AdapterConfiguration.JobLease.DO_NOT_USE, "of-the-module");
          assertWorker(
              overlay.workerSettingsFor("unknown-module", "Other", "any", "c8"), 24, Duration.ofMillis(250),
              Duration.ofSeconds(20), true, Duration.ofMinutes(30), Duration.ofMinutes(4),
              Camunda8AdapterConfiguration.JobLease.USE, "of-the-adapter");
          Assertions.assertTrue(
              overlay.workerSettingsFor("loans", "Loan", "check", "unknown-adapter").name().isEmpty());
          Assertions.assertEquals(3, overlay.workerKeysBelowTheAdapter("c8").size());

        });

  }

  @Test
  @DisplayName("a task whose worker may hold no job ends the start, and the message names the key")
  public void aWorkerWithoutAnyJobEndsTheStart() {

    final var key = "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.max-jobs-active";
    adapterContext(key
        + "=0")
        .run(context -> {

          Assertions.assertNotNull(context.getStartupFailure());
          Throwable root = context.getStartupFailure();
          while (root.getCause() != null) {
            root = root.getCause();
          }
          Assertions.assertTrue(root.getMessage().contains(key), root.getMessage());

        });

  }

  private static void assertWorker(
      final Camunda8WorkerSettings settings,
      final int maxJobsActive,
      final Duration pollInterval,
      final Duration requestTimeout,
      final boolean streamEnabled,
      final Duration streamTimeout,
      final Duration streamInactivityTimeout,
      final Camunda8AdapterConfiguration.JobLease jobLease,
      final String name) {

    Assertions.assertEquals(maxJobsActive, settings.maxJobsActive().orElseThrow().value());
    Assertions.assertEquals(pollInterval, settings.pollInterval().orElseThrow().value());
    Assertions.assertEquals(requestTimeout, settings.requestTimeout().orElseThrow().value());
    Assertions.assertEquals(streamEnabled, settings.streamEnabled().orElseThrow().value());
    Assertions.assertEquals(streamTimeout, settings.streamTimeout().orElseThrow().value());
    Assertions.assertEquals(streamInactivityTimeout, settings.streamInactivityTimeout().orElseThrow().value());
    Assertions.assertEquals(jobLease, settings.jobLease().orElseThrow().value());
    Assertions.assertEquals(name, settings.name().orElseThrow().value());

  }

}
