package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.CamundaClientBuilder;
import io.camunda.client.CamundaClientConfiguration;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The client of this line cannot limit how long opening a REST connection takes. So the key is
 * accepted, changes nothing, and the start says so in one line. An application which moves
 * between lines carries one configuration.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8ConnectTimeoutTest {

  @Test
  @DisplayName("This line has no connect timeout")
  public void thisLineHasNoConnectTimeout() {

    assertFalse(Camunda8ConnectTimeout.supportedByThisLine());

  }

  @Test
  @DisplayName("A configured adapter boots without the key, and with it gets one line")
  public void theKeyIsAcceptedAndIgnored() {

    final var lines = new ArrayList<String>();
    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setRestAddress("http://localhost:8080");

    configuration.validateConnectTimeout("c8", lines::add);
    assertTrue(lines.isEmpty(), "without the key there is nothing to say");

    configuration.setConnectTimeout(Duration.ofSeconds(2));
    configuration.validateConnectTimeout("c8", lines::add);
    assertEquals(1, lines.size());
    assertTrue(lines.getFirst().contains("vanillabp.adapters.c8.connect-timeout"), lines.toString());
    assertTrue(lines.getFirst().contains("no effect on this release line"), lines.toString());

    // and the client is built as if the key were not there
    try (final var factory = new Camunda8ClientFactory("c8", configuration)) {
      assertNotNull(factory.getClient());
    }

  }

  @Test
  @DisplayName("Nothing is asked of the client, and no variable is compared")
  public void nothingReachesTheClient() {

    final var builder = mock(CamundaClientBuilder.class, RETURNS_SELF);
    Camunda8ConnectTimeout.apply(builder, Duration.ofSeconds(2));
    assertTrue(mockingDetails(builder).getInvocations().isEmpty(), "the client is built exactly as before");

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setConnectTimeout(Duration.ofSeconds(2));
    assertTrue(Camunda8ConnectTimeout
        .environmentOverrides(
            "c8", configuration, mock(CamundaClientConfiguration.class), Map.of("CAMUNDA_CONNECT_TIMEOUT", "5000")::get)
        .isEmpty());

  }

}
