package io.vanillabp.camunda8.springboot.removedkey;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import io.vanillabp.camunda8.springboot.refusedstart.RefusedStartTestApplication;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A key of this adapter which holds a time takes an ISO-8601 duration only. A number without a
 * unit and a short form such as <code>10s</code> end the start, at every level the key is read
 * at, and the message says what to write instead. All of them are named in one message. The
 * start ends before the adapter talks to a cluster, so this test needs no cluster.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TimesNotWrittenAsIsoDurationsEndTheStartTest {

  private static final String WORKFLOW_LEVEL = "vanillabp.workflow-modules.test-app.workflows.RefusedStartProcess.adapters.c8";

  private static final String TASK_LEVEL = "vanillabp.workflow-modules.test-app.workflows.RefusedStartProcess.tasks.someTask.adapters.c8";

  @Test
  @DisplayName("a number without a unit and a short form end the start, each with the ISO form to write")
  public void numbersAndShortFormsEndTheStart() {

    final var message = whatTheStartSays(
        "vanillabp.adapters.c8.job-timeout=1500",
        "vanillabp.adapters.c8.request-timeout=10s",
        "vanillabp.adapters.c8.health-timeout=7d",
        "vanillabp.adapters.c8.auth.connect-timeout=0",
        WORKFLOW_LEVEL
            + ".job-timeout=5m",
        TASK_LEVEL
            + ".retry-backoff=30s");

    assertTrue(
        message.contains("A key which holds a time takes an ISO-8601 duration only, such as 'PT10S', 'PT5M' or 'P7D'."),
        "expected the refusal of the platform's helper but got:\n"
            + message);
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.job-timeout' is 1500, a number without a unit. Spring Boot reads such a number as "
                + "milliseconds and Quarkus as seconds, so VanillaBP reads neither. Write an ISO-8601 duration: "
                + "'PT1.5S' if you meant 1500 milliseconds, or 'PT25M' if you meant 1500 seconds."),
        message);
    assertTrue(
        message
            .contains("'vanillabp.adapters.c8.request-timeout' is '10s'. Write it as an ISO-8601 duration: 'PT10S'."),
        message);
    assertTrue(
        message.contains("'vanillabp.adapters.c8.health-timeout' is '7d'. Write it as an ISO-8601 duration: 'P7D'."),
        message);
    // the client refuses a timeout of the authorization server which is not positive
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.auth.connect-timeout' is 0, a number without a unit. Write an ISO-8601 duration "
                + "of one millisecond or longer, such as 'PT5S'."),
        message);
    assertTrue(
        message.contains("'"
            + WORKFLOW_LEVEL
            + ".job-timeout' is '5m'. Write it as an ISO-8601 duration: 'PT5M'."),
        message);
    assertTrue(
        message.contains("'"
            + TASK_LEVEL
            + ".retry-backoff' is '30s'. Write it as an ISO-8601 duration: 'PT30S'."),
        message);

  }

  @Test
  @DisplayName("zero is refused where the client cannot work with it, and a negative time everywhere")
  public void zeroAndNegativeTimesEndTheStart() {

    final var message = whatTheStartSays(
        "vanillabp.adapters.c8.poll-interval=PT0S",
        "vanillabp.adapters.c8.keep-alive=-PT1S",
        "vanillabp.adapters.c8.connect-timeout=-PT1S");

    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.poll-interval' is 'PT0S', which is zero. Write one millisecond or longer, such as 'PT5S'."),
        message);
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.keep-alive' is '-PT1S', which is negative. Write one millisecond or longer, such as 'PT5S'."),
        message);
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.connect-timeout' is '-PT1S', which is negative. Write 'PT0S' or more."),
        message);

  }

  @Test
  @DisplayName("an empty time ends the start and names the default which removing the key keeps")
  public void emptyTimesEndTheStart() {

    final var message = whatTheStartSays(
        "vanillabp.adapters.c8.job-timeout=",
        "vanillabp.adapters.c8.health-timeout=",
        "vanillabp.adapters.c8.poll-interval=",
        WORKFLOW_LEVEL
            + ".job-timeout=");

    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.job-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key "
                + "to keep the default 'PT5M'."),
        message);
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.health-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the "
                + "key to keep the default 'PT2S'."),
        message);
    // the client's default applies, which the adapter does not name
    assertTrue(
        message.contains(
            "'vanillabp.adapters.c8.poll-interval' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key."),
        message);
    // the key takes the value of the wider level
    assertTrue(
        message.contains("'"
            + WORKFLOW_LEVEL
            + ".job-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key."),
        message);

  }

  private static String whatTheStartSays(
      final String... properties) {

    // on the command line, so they win over the values the configuration file sets
    final var commandLine = Arrays
        .stream(properties)
        .map(property -> "--"
            + property)
        .toArray(String[]::new);
    final var failure = assertThrows(
        RuntimeException.class,
        () -> new SpringApplicationBuilder(RefusedStartTestApplication.class)
            .web(WebApplicationType.NONE)
            .properties("spring.config.name=camunda8-refused-start-it")
            .run(commandLine)
            .close());

    final var causes = new StringBuilder();
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      causes
          .append(cause.getMessage())
          .append('\n');
    }
    return causes.toString();

  }

}
