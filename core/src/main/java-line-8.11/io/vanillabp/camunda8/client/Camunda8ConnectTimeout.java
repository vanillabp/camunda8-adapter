package io.vanillabp.camunda8.client;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import io.camunda.client.CamundaClientBuilder;
import io.camunda.client.CamundaClientConfiguration;

/**
 * Would hand the client how long it may take to open a REST connection to the cluster. This is
 * the 8.11 variant, and the client of this line has no such setting. The client of the 8.8 line
 * has it from 8.8.50 on.
 * <p>
 * The key is accepted here and ignored, and the start says so in one line, see
 * {@link Camunda8AdapterConfiguration#validateConnectTimeout}. An application which moves
 * between lines keeps one configuration. When the client of this line gets the setting, this
 * class calls it like the 8.8 variant does.
 */
final class Camunda8ConnectTimeout {

  private Camunda8ConnectTimeout() {
  }

  /**
   * Whether the client of this release line can limit how long opening a connection takes.
   *
   * @return <code>false</code>: the client this line is compiled against has no such setting
   */
  static boolean supportedByThisLine() {

    return false;

  }

  /**
   * Does nothing, because the client of this line has no connect timeout.
   *
   * @param builder The builder of the client of this adapter instance, left alone
   * @param connectTimeout The validated timeout, ignored on this line
   */
  static void apply(
      final CamundaClientBuilder builder,
      final Duration connectTimeout) {

    // nothing to call, the start has already said that the key has no effect here

  }

  /**
   * Finds nothing, because the client of this line reads no <code>CAMUNDA_CONNECT_TIMEOUT</code>.
   *
   * @param adapterId The adapter id
   * @param configuration What the adapter configured
   * @param clientConfiguration What the built client reports
   * @param environment Reads an environment variable
   * @return Nothing
   */
  static List<Camunda8EnvironmentOverrides.Override> environmentOverrides(
      final String adapterId,
      final Camunda8AdapterConfiguration configuration,
      final CamundaClientConfiguration clientConfiguration,
      final Function<String, String> environment) {

    return List.of();

  }

}
