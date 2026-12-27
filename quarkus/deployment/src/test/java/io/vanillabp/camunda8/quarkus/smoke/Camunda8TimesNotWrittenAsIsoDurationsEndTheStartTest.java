package io.vanillabp.camunda8.quarkus.smoke;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A key of this adapter which holds a time takes an ISO-8601 duration only. A number without a
 * unit and a short form such as <code>10s</code> end the start, at every level the key is read
 * at, and the message says what to write instead. SmallRye would read <code>1500</code> as
 * seconds, so the message offers both readings, the same words as on Spring Boot. The start ends
 * before the adapter talks to a cluster, so this test needs no cluster. A value written as an
 * ISO-8601 duration is read at every level in {@link Camunda8JobTimeoutOverlayTest}.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TimesNotWrittenAsIsoDurationsEndTheStartTest {

  private static final String WORKFLOW_LEVEL = "vanillabp.workflow-modules.test-app.workflows.TaskProcess.adapters.c8";

  private static final String TASK_LEVEL = "vanillabp.workflow-modules.test-app.workflows.TaskProcess.tasks.happyTask.adapters.c8";

  @RegisterExtension
  static final QuarkusExtensionTest extensionTest = new QuarkusExtensionTest()
      .setArchiveProducer(() -> ShrinkWrap
          .create(JavaArchive.class)
          .addClass(Aggregate.class)
          .addClass(SampleWorkflowService.class)
          .addClass(TestPhaseTwoOutbox.class)
          .addAsResource("application.yaml")
          .addAsResource("workflow-module-descriptor/workflow-module", "META-INF/workflow-module"))
      .overrideConfigKey("vanillabp.adapters.c8.job-timeout", "1500")
      .overrideConfigKey("vanillabp.adapters.c8.request-timeout", "10s")
      .overrideConfigKey("vanillabp.adapters.c8.health-timeout", "7d")
      .overrideConfigKey("vanillabp.adapters.c8.auth.connect-timeout", "0")
      .overrideConfigKey("vanillabp.adapters.c8.poll-interval", "PT0S")
      .overrideConfigKey("vanillabp.adapters.c8.keep-alive", "-PT1S")
      .overrideConfigKey("vanillabp.adapters.c8.connect-timeout", "-PT1S")
      .overrideConfigKey(WORKFLOW_LEVEL
          + ".job-timeout", "5m")
      .overrideConfigKey(TASK_LEVEL
          + ".retry-backoff", "30s")
      .assertException(throwable -> {
        final var causes = new StringBuilder();
        for (var cause = throwable; cause != null; cause = cause.getCause()) {
          causes
              .append(cause.getMessage())
              .append('\n');
        }
        final var message = causes.toString();
        Assertions.assertTrue(
            message.contains(
                "A key which holds a time takes an ISO-8601 duration only, such as 'PT10S', 'PT5M' or 'P7D'."),
            "expected the refusal of the platform's helper but got:\n"
                + message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.job-timeout' is 1500, a number without a unit. Spring Boot reads such a number as "
                    + "milliseconds and Quarkus as seconds, so VanillaBP reads neither. Write an ISO-8601 duration: "
                    + "'PT1.5S' if you meant 1500 milliseconds, or 'PT25M' if you meant 1500 seconds."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.request-timeout' is '10s'. Write it as an ISO-8601 duration: 'PT10S'."),
            message);
        Assertions.assertTrue(
            message
                .contains("'vanillabp.adapters.c8.health-timeout' is '7d'. Write it as an ISO-8601 duration: 'P7D'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.auth.connect-timeout' is 0, a number without a unit. Write an ISO-8601 duration "
                    + "of one millisecond or longer, such as 'PT5S'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.poll-interval' is 'PT0S', which is zero. Write one millisecond or longer, such as 'PT5S'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.keep-alive' is '-PT1S', which is negative. Write one millisecond or longer, such as 'PT5S'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.connect-timeout' is '-PT1S', which is negative. Write 'PT0S' or more."),
            message);
        Assertions.assertTrue(
            message.contains("'"
                + WORKFLOW_LEVEL
                + ".job-timeout' is '5m'. Write it as an ISO-8601 duration: 'PT5M'."),
            message);
        Assertions.assertTrue(
            message.contains("'"
                + TASK_LEVEL
                + ".retry-backoff' is '30s'. Write it as an ISO-8601 duration: 'PT30S'."),
            message);
      });

  @Test
  public void numbersAndShortFormsEndTheStart() {
    // never runs, because the start fails as expected
  }

}
