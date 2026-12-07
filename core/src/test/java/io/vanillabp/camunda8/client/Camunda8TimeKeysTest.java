package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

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
          "ended-workflow-visibility-timeout");

  private static final List<String> ZERO_CANNOT_WORK = List
      .of(
          "job-timeout",
          "async-task-lock-renewal",
          "poll-interval",
          "request-timeout",
          "stream-timeout",
          "keep-alive",
          "connect-timeout",
          "read-timeout");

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
        .forEach(lastStep -> assertEquals(
            "'vanillabp.adapters.c8.%s' is 'PT0S', which is zero. Write one millisecond or longer, such as 'PT5S'."
                .formatted(lastStep),
            Camunda8TimeKeys
                .whatIsWrongWith("vanillabp.adapters.c8."
                    + lastStep, lastStep, "PT0S")
                .orElseThrow()));
    assertTrue(
        Camunda8TimeKeys
            .whatIsWrongWith("vanillabp.adapters.c8.job-timeout", "job-timeout", "PT0.001S")
            .isEmpty(),
        "one millisecond is the shortest time accepted");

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
