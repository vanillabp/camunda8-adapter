package io.vanillabp.camunda8.client;

import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.function.Function;

import io.camunda.client.CamundaClientBuilder;
import io.camunda.client.CamundaClientConfiguration;

/**
 * Hands the client how long it may take to open a REST connection to the cluster. This is
 * the 8.8 variant.
 * <p>
 * The client of this line has the setting from 8.8.50 on, and the line is built against such a
 * client. Without the key the adapter calls nothing, so the client keeps its own default and
 * still reads <code>CAMUNDA_CONNECT_TIMEOUT</code>. {@link Duration#ZERO} switches the limit off,
 * as the client does it.
 */
final class Camunda8ConnectTimeout {

  private Camunda8ConnectTimeout() {
  }

  /**
   * Whether the client of this release line can limit how long opening a connection takes.
   *
   * @return <code>true</code>: the client has it from 8.8.50 on
   */
  static boolean supportedByThisLine() {

    return true;

  }

  /**
   * Sets the connect timeout on the builder, where one is configured.
   *
   * @param builder The builder of the client of this adapter instance
   * @param connectTimeout The validated timeout, or <code>null</code> to leave the client's own
   *          default alone
   */
  static void apply(
      final CamundaClientBuilder builder,
      final Duration connectTimeout) {

    if (connectTimeout != null) {
      builder.connectTimeout(connectTimeout);
    }

  }

  /**
   * Names <code>CAMUNDA_CONNECT_TIMEOUT</code> where it replaced the configured value.
   *
   * @param adapterId The adapter id
   * @param configuration What the adapter configured
   * @param clientConfiguration What the built client reports
   * @param environment Reads an environment variable
   * @return The override, or nothing
   */
  static List<Camunda8EnvironmentOverrides.Override> environmentOverrides(
      final String adapterId,
      final Camunda8AdapterConfiguration configuration,
      final CamundaClientConfiguration clientConfiguration,
      final Function<String, String> environment) {

    final var overrides = new LinkedList<Camunda8EnvironmentOverrides.Override>();
    Camunda8EnvironmentOverrides.compare(
        overrides, environment, "CAMUNDA_CONNECT_TIMEOUT", null,
        Camunda8AdapterConfiguration.propertyKey(adapterId, "connect-timeout"),
        asString(configuration.getConnectTimeout()), asString(clientConfiguration.getConnectTimeout()));
    return overrides;

  }

  private static String asString(
      final Duration value) {

    return value == null
        ? null
        : value.toString();

  }

}
