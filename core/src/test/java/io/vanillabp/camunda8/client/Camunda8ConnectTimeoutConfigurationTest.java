package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the start accepts as the connect timeout of the cluster connection, on every line. What
 * each line does with an accepted value is in <code>Camunda8ConnectTimeoutTest</code> of that
 * line.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8ConnectTimeoutConfigurationTest {

  @Test
  @DisplayName("without the key nothing is checked and nothing is said")
  public void withoutTheKeyNothingHappens() {

    final var lines = new ArrayList<String>();
    new Camunda8AdapterConfiguration().validateConnectTimeout("c8", lines::add);
    assertTrue(lines.isEmpty(), lines.toString());

  }

  @Test
  @DisplayName("a negative value ends the start, and the message names the key")
  public void aNegativeValueEndsTheStart() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setConnectTimeout(Duration.ofSeconds(-1));

    final var refusal = assertThrows(
        IllegalStateException.class,
        () -> configuration.validateConnectTimeout("c8", line -> {
        }));
    assertTrue(refusal.getMessage().contains("'vanillabp.adapters.c8.connect-timeout: PT-1S'"), refusal.getMessage());
    assertTrue(refusal.getMessage().contains("cannot be negative"), refusal.getMessage());

  }

  @Test
  @DisplayName("more than one hour ends the start on every line, because the client refuses it")
  public void moreThanOneHourEndsTheStart() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setConnectTimeout(Duration.ofHours(1).plusMillis(1));

    final var refusal = assertThrows(
        IllegalStateException.class,
        () -> configuration.validateConnectTimeout("c8", line -> {
        }));
    assertTrue(refusal.getMessage().contains("'vanillabp.adapters.c8.connect-timeout"), refusal.getMessage());
    assertTrue(refusal.getMessage().contains("PT1H"), refusal.getMessage());

    configuration.setConnectTimeout(Duration.ofHours(1));
    assertDoesNotThrow(() -> configuration.validateConnectTimeout("c8", line -> {
    }));

  }

  @Test
  @DisplayName("zero is accepted, it switches the limit off")
  public void zeroIsAccepted() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setConnectTimeout(Duration.ZERO);
    assertDoesNotThrow(() -> configuration.validateConnectTimeout("c8", line -> {
    }));

  }

}
