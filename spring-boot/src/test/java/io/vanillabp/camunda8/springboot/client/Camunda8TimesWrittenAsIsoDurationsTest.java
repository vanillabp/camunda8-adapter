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
import io.vanillabp.camunda8.client.Camunda8ClientFactoryRegistry;
import io.vanillabp.camunda8.wiring.Camunda8JobTimeoutResolver;
import io.vanillabp.camunda8.wiring.Camunda8RetryBackoffResolver;
import io.vanillabp.integration.processservice.SpringBootMigrationAdapterAutoConfiguration;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A key of this adapter which holds a time and is written as an ISO-8601 duration is read as
 * before, at every level, and a key nobody writes keeps its default. The keys which end the
 * start are in {@code Camunda8TimesNotWrittenAsIsoDurationsEndTheStartTest}. None of these tests
 * needs a cluster: the client is built, but it does not connect.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TimesWrittenAsIsoDurationsTest {

  private static final String ID = "c8";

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
  @DisplayName("an ISO-8601 duration is read at every level the key is read at")
  public void isoDurationsAreRead() {

    adapterContext(
        "vanillabp.adapters.c8.job-timeout=PT30S",
        "vanillabp.adapters.c8.retry-backoff=PT0S",
        "vanillabp.adapters.c8.async-task-lock-renewal=PT2M",
        "vanillabp.adapters.c8.shutdown-grace=PT5S",
        "vanillabp.adapters.c8.health-timeout=PT0S",
        "vanillabp.adapters.c8.startup-wait=PT30S",
        "vanillabp.adapters.c8.workflow-visibility-timeout=PT12S",
        "vanillabp.adapters.c8.ended-workflow-visibility-timeout=PT0S",
        "vanillabp.adapters.c8.poll-interval=PT0.25S",
        "vanillabp.adapters.c8.request-timeout=PT20S",
        "vanillabp.adapters.c8.stream-timeout=PT30M",
        "vanillabp.adapters.c8.keep-alive=PT30S",
        "vanillabp.adapters.c8.connect-timeout=PT0S",
        // the timeouts of the authorization server need a method which talks to one
        "vanillabp.adapters.c8.auth.method=basic",
        "vanillabp.adapters.c8.auth.username=demo",
        "vanillabp.adapters.c8.auth.password=demo",
        "vanillabp.adapters.c8.auth.connect-timeout=PT3S",
        "vanillabp.adapters.c8.auth.read-timeout=PT4S",
        "vanillabp.workflow-modules.loans.adapters.c8.job-timeout=PT20S",
        "vanillabp.workflow-modules.loans.workflows.Loan.adapters.c8.job-timeout=PT10S",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.job-timeout=PT2S",
        "vanillabp.workflow-modules.loans.workflows.Loan.tasks.check.adapters.c8.retry-backoff=P1D")
        .run(context -> {

          Assertions.assertNull(context.getStartupFailure(), "context should start");
          final var configuration = configurationOf(context
              .getBean(Camunda8ClientFactoryRegistry.class));
          Assertions.assertEquals(Duration.ofSeconds(30), configuration.getJobTimeout());
          Assertions.assertEquals(Duration.ZERO, configuration.getRetryBackoff());
          Assertions.assertEquals(Duration.ofMinutes(2), configuration.getAsyncTaskLockRenewal());
          Assertions.assertEquals(Duration.ofSeconds(5), configuration.getShutdownGrace());
          Assertions.assertEquals(Duration.ZERO, configuration.getHealthTimeout());
          Assertions.assertEquals(Duration.ofSeconds(30), configuration.getStartupWait());
          Assertions.assertEquals(Duration.ofSeconds(12), configuration.getWorkflowVisibilityTimeout());
          Assertions.assertEquals(Duration.ZERO, configuration.getEndedWorkflowVisibilityTimeout());
          Assertions.assertEquals(Duration.ofMillis(250), configuration.getPollInterval());
          Assertions.assertEquals(Duration.ofSeconds(20), configuration.getRequestTimeout());
          Assertions.assertEquals(Duration.ofMinutes(30), configuration.getStreamTimeout());
          Assertions.assertEquals(Duration.ofSeconds(30), configuration.getKeepAlive());
          Assertions.assertEquals(Duration.ZERO, configuration.getConnectTimeout());
          Assertions.assertEquals(Duration.ofSeconds(3), configuration.getAuth().getConnectTimeout());
          Assertions.assertEquals(Duration.ofSeconds(4), configuration.getAuth().getReadTimeout());

          final var overlay = context.getBean(VanillaBpCamunda8Properties.class);
          Assertions.assertEquals(Duration.ofSeconds(2), overlay.jobTimeoutFor("loans", "Loan", "check", ID));
          Assertions.assertEquals(Duration.ofSeconds(10), overlay.jobTimeoutFor("loans", "Loan", "other", ID));
          Assertions.assertEquals(Duration.ofSeconds(20), overlay.jobTimeoutFor("loans", "Other", "any", ID));
          Assertions.assertEquals(Duration.ofSeconds(30), overlay.jobTimeoutFor("other", "Other", "any", ID));
          Assertions.assertEquals(Duration.ofDays(1), overlay.retryBackoffFor("loans", "Loan", "check", ID));
          Assertions.assertEquals(Duration.ZERO, overlay.retryBackoffFor("loans", "Loan", "other", ID));

        });

  }

  @Test
  @DisplayName("a key nobody writes keeps its default")
  public void defaultsStayTheSame() {

    adapterContext().run(context -> {

      Assertions.assertNull(context.getStartupFailure(), "context should start");
      final var configuration = configurationOf(context.getBean(Camunda8ClientFactoryRegistry.class));
      Assertions.assertEquals(Duration.ofHours(1), configuration.resolvedAsyncTaskLockRenewal());
      Assertions.assertEquals(Duration.ofSeconds(10), configuration.resolvedRetryBackoff());
      Assertions.assertEquals(Duration.ofSeconds(20), configuration.resolvedShutdownGrace());
      Assertions.assertEquals(Duration.ofSeconds(2), configuration.resolvedHealthTimeout());
      Assertions.assertEquals(Duration.ofMinutes(10), configuration.resolvedStartupWait());
      Assertions.assertEquals(Duration.ofSeconds(10), configuration.resolvedRequestTimeout());
      Assertions.assertEquals(Duration.ofSeconds(10), configuration.workflowVisibilityWindow());
      Assertions.assertEquals(Duration.ofSeconds(3), configuration.endedWorkflowVisibilityWindow());
      // the keys the adapter passes on to the client stay empty, so the client keeps its own default
      Assertions.assertNull(configuration.getPollInterval());
      Assertions.assertNull(configuration.getStreamTimeout());
      Assertions.assertNull(configuration.getKeepAlive());
      Assertions.assertNull(configuration.getConnectTimeout());
      Assertions.assertNull(configuration.getAuth().getConnectTimeout());
      Assertions.assertNull(configuration.getAuth().getReadTimeout());

      final var overlay = context.getBean(VanillaBpCamunda8Properties.class);
      Assertions.assertEquals(
          Camunda8JobTimeoutResolver.DEFAULT_JOB_TIMEOUT,
          overlay.jobTimeoutFor("loans", "Loan", "check", ID));
      Assertions.assertEquals(
          Camunda8RetryBackoffResolver.DEFAULT_RETRY_BACKOFF,
          overlay.retryBackoffFor("loans", "Loan", "check", ID));

    });

  }

  private static Camunda8AdapterConfiguration configurationOf(
      final Camunda8ClientFactoryRegistry registry) {

    return registry
        .getFactory(ID)
        .getConfiguration();

  }

}
