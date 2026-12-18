package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.CamundaClientConfiguration;
import io.camunda.client.impl.CamundaClientBuilderImpl;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The client of this line can limit how long opening a REST connection takes, and the key
 * reaches it. Building a client does not contact any cluster.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8ConnectTimeoutTest {

  @Test
  @DisplayName("This line has a connect timeout")
  public void thisLineHasAConnectTimeout() {

    assertTrue(Camunda8ConnectTimeout.supportedByThisLine());

  }

  @Test
  @DisplayName("The key reaches the client, and the start says nothing about it")
  public void theKeyReachesTheClient() {

    final var configuration = configured();
    configuration.setConnectTimeout(Duration.ofSeconds(2));

    final var lines = new ArrayList<String>();
    configuration.validateConnectTimeout("c8", lines::add);
    assertTrue(lines.isEmpty(), "the key works here, so there is nothing to say: "
        + lines);

    try (final var factory = new Camunda8ClientFactory("c8", configuration)) {
      assertEquals(Duration.ofSeconds(2), factory.getClient().getConfiguration().getConnectTimeout());
    }

  }

  @Test
  @DisplayName("PT0S reaches the client, which then sets no limit")
  public void zeroSwitchesTheLimitOff() {

    final var configuration = configured();
    configuration.setConnectTimeout(Duration.ZERO);
    try (final var factory = new Camunda8ClientFactory("c8", configuration)) {
      assertEquals(Duration.ZERO, factory.getClient().getConfiguration().getConnectTimeout());
    }

  }

  @Test
  @DisplayName("Without the key the client keeps its own default")
  public void withoutTheKeyTheClientKeepsItsDefault() {

    try (final var factory = new Camunda8ClientFactory("c8", configured())) {
      assertEquals(
          CamundaClientBuilderImpl.DEFAULT_CONNECT_TIMEOUT,
          factory.getClient().getConfiguration().getConnectTimeout());
    }

  }

  @Test
  @DisplayName("CAMUNDA_CONNECT_TIMEOUT is named where it replaced the configured value")
  public void theVariableIsNamed() {

    final var configuration = configured();
    configuration.setConnectTimeout(Duration.ofSeconds(2));
    // a mock, because the client reads the real environment, which a test cannot set
    final var clientConfiguration = mock(CamundaClientConfiguration.class);
    when(clientConfiguration.getConnectTimeout()).thenReturn(Duration.ofSeconds(5));

    final var overrides = Camunda8ConnectTimeout.environmentOverrides(
        "c8", configuration, clientConfiguration, Map.of("CAMUNDA_CONNECT_TIMEOUT", "5000")::get);

    assertEquals(1, overrides.size(), overrides.toString());
    assertEquals("CAMUNDA_CONNECT_TIMEOUT", overrides.getFirst().variable());
    assertEquals("vanillabp.adapters.c8.connect-timeout", overrides.getFirst().propertyKey());
    assertEquals("PT2S", overrides.getFirst().configured());
    assertEquals("PT5S", overrides.getFirst().effective());

  }

  private static Camunda8AdapterConfiguration configured() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setRestAddress("http://localhost:8080");
    return configuration;

  }

}
