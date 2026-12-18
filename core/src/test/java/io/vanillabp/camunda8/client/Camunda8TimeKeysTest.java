package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * Which key of this adapter which holds a time accepts zero. Zero switches something off where
 * it is allowed. Where it is not, the client refuses it, or a worker which polls at an interval of
 * zero never sleeps. The words of the messages belong to the platform's helper and are checked
 * where a start ends with them.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TimeKeysTest {

  private static final List<String> ZERO_SWITCHES_SOMETHING_OFF = List
      .of(
          "retry-backoff",
          "shutdown-grace",
          "health-timeout",
          "startup-wait",
          "workflow-visibility-timeout",
          "ended-workflow-visibility-timeout",
          // the connection to the cluster. The client then waits as long as it takes
          "connect-timeout");

  private static final List<String> ZERO_CANNOT_WORK = List
      .of(
          "job-timeout",
          "async-task-lock-renewal",
          "poll-interval",
          "request-timeout",
          "stream-timeout",
          "keep-alive",
          // the token request. The same last step right in the adapter section accepts zero
          "auth.connect-timeout",
          "auth.read-timeout");

  @Test
  @DisplayName("zero is accepted where it switches something off")
  public void zeroWhereItSwitchesSomethingOff() {

    ZERO_SWITCHES_SOMETHING_OFF
        .forEach(lastStep -> assertTrue(
            Camunda8TimeKeys
                .whatIsWrongWith("vanillabp.adapters.c8."
                    + lastStep, lastStep, "PT0S")
                .isEmpty(),
            lastStep));

  }

  @Test
  @DisplayName("zero is refused where nothing can work with it")
  public void zeroWhereNothingCanWorkWithIt() {

    ZERO_CANNOT_WORK
        .forEach(path -> assertEquals(
            "'vanillabp.adapters.c8.%s' is 'PT0S', which is zero. Write one millisecond or longer, such as 'PT5S'."
                .formatted(path),
            Camunda8TimeKeys
                .whatIsWrongWith("vanillabp.adapters.c8."
                    + path, path.substring(path.lastIndexOf('.') + 1), "PT0S")
                .orElseThrow()));
    assertTrue(
        Camunda8TimeKeys
            .whatIsWrongWith("vanillabp.adapters.c8.job-timeout", "job-timeout", "PT0.001S")
            .isEmpty(),
        "one millisecond is the shortest time accepted");

  }

  @Test
  @DisplayName("an empty time names the default of the adapter section, and only there")
  public void anEmptyTimeNamesTheDefaultOfTheAdapterSection() {

    final var defaults = Map
        .of(
            "job-timeout", "PT5M",
            "retry-backoff", "PT10S",
            "async-task-lock-renewal", "PT1H",
            "shutdown-grace", "PT20S",
            "health-timeout", "PT2S",
            "startup-wait", "PT10M",
            "workflow-visibility-timeout", "PT10S",
            "ended-workflow-visibility-timeout", "PT3S",
            "request-timeout", "PT10S");
    defaults
        .forEach((
            lastStep,
            theDefault) -> assertEquals(
                "'vanillabp.adapters.c8.%s' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key to keep the default '%s'."
                    .formatted(lastStep, theDefault),
                Camunda8TimeKeys
                    .whatIsWrongWith("vanillabp.adapters.c8."
                        + lastStep, lastStep, "")
                    .orElseThrow()));
    assertEquals(Duration.ofMinutes(5), Camunda8TimeKeys
        .defaultOf("vanillabp.adapters.\"c8.eu\".job-timeout", "job-timeout")
        .orElseThrow(), "an id with a dot, written in quotes");

    // the client's default applies to these, and a wider level to the scoped keys
    for (final var key : List
        .of(
            "vanillabp.adapters.c8.poll-interval",
            "vanillabp.adapters.c8.stream-timeout",
            "vanillabp.adapters.c8.keep-alive",
            "vanillabp.adapters.c8.connect-timeout",
            "vanillabp.adapters.c8.auth.connect-timeout",
            "vanillabp.adapters.c8.auth.read-timeout",
            "vanillabp.workflow-modules.m.adapters.c8.job-timeout",
            "vanillabp.workflow-modules.m.workflows.W.tasks.t.adapters.c8.retry-backoff")) {
      final var lastStep = key.substring(key.lastIndexOf('.') + 1);
      assertEquals(
          "'%s' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key.".formatted(key),
          Camunda8TimeKeys
              .whatIsWrongWith(key, lastStep, " ")
              .orElseThrow());
    }

  }

  @Test
  @DisplayName("the connect timeout of the cluster connection accepts zero, the one of the token request does not")
  public void theTwoConnectTimeoutsDifferAtTheirLowerEnd() {

    assertTrue(
        Camunda8TimeKeys
            .whatIsWrongWith("vanillabp.adapters.\"c8.eu\".connect-timeout", "connect-timeout", "PT0S")
            .isEmpty(),
        "an id with a dot, written in quotes, is still the adapter section");
    assertEquals(
        "'vanillabp.adapters.c8.connect-timeout' is '-PT1S', which is negative. Write 'PT0S' or more.",
        Camunda8TimeKeys
            .whatIsWrongWith("vanillabp.adapters.c8.connect-timeout", "connect-timeout", "-PT1S")
            .orElseThrow());
    assertTrue(Camunda8TimeKeys
        .whatIsWrongWith("vanillabp.adapters.c8.auth.connect-timeout", "connect-timeout", "PT0S")
        .isPresent());

  }

  @Test
  @DisplayName("a key which holds no time is not checked, and the removed key is left to its own refusal")
  public void otherKeysAreNotChecked() {

    assertTrue(Camunda8TimeKeys.lowestOf("async-task-timeout").isEmpty());
    assertTrue(Camunda8TimeKeys.lowestOf("max-jobs-active").isEmpty());
    assertTrue(
        Camunda8TimeKeys
            .whatIsWrongWith("vanillabp.adapters.c8.async-task-timeout", "async-task-timeout", "14d")
            .isEmpty());

  }

}
