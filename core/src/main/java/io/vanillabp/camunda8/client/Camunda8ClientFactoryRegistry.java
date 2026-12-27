package io.vanillabp.camunda8.client;

import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Holds the {@link Camunda8ClientFactory} of every configured Camunda 8 adapter
 * instance, keyed by adapter ID. The platform integration (Spring Boot / Quarkus) creates
 * it ONCE per application. It builds the factories EAGERLY, one per configured adapter id
 * of type {@code camunda8}, and each is validated at startup (see
 * {@link Camunda8StartupValidation}). It is registered as a managed bean. So its
 * {@link #close()} runs on application shutdown and closes all clients.
 */
public class Camunda8ClientFactoryRegistry implements AutoCloseable {

  private final Map<String, Camunda8ClientFactory> factories;

  /**
   * Builds one factory per configured adapter id, eagerly. So a connection which nobody can
   * use is found while the application boots.
   *
   * @param configurationsByAdapterId The connection configuration of every
   *          configured adapter id of type {@code camunda8} (the id set always
   *          comes from the platform's core properties)
   */
  public Camunda8ClientFactoryRegistry(
      final Map<String, Camunda8AdapterConfiguration> configurationsByAdapterId) {

    this(configurationsByAdapterId, false);

  }

  /**
   * Builds one factory per configured adapter id, which all may get their cluster from a test
   * runtime.
   *
   * @param configurationsByAdapterId The connection configuration of every configured adapter
   *          id of type {@code camunda8}
   * @param followsATestRuntime Whether a test runtime hands over the cluster before each test
   *          method. Then every adapter id of type {@code camunda8} connects to that one cluster,
   *          and none of them uses its configured connection
   */
  public Camunda8ClientFactoryRegistry(
      final Map<String, Camunda8AdapterConfiguration> configurationsByAdapterId,
      final boolean followsATestRuntime) {

    this.factories = configurationsByAdapterId
        .entrySet()
        .stream()
        .collect(Collectors.toUnmodifiableMap(
            Map.Entry::getKey,
            entry -> new Camunda8ClientFactory(entry.getKey(), entry.getValue(), followsATestRuntime)));
    tellEachFactoryWhoSharesItsCluster(configurationsByAdapterId, followsATestRuntime);

  }

  /**
   * Which adapter ids address the SAME cluster.
   * <p>
   * A job key, a user-task key and a process-instance key are unique per cluster. So two
   * ids which share one cluster are handed each other's keys. Their awareness probes have
   * to check which scope a key belongs to before they answer. Only this registry sees all
   * configured ids at once. So the question is answered here, once at startup and not per
   * probe.
   *
   * @param configurationsByAdapterId The connection configuration of every configured id
   * @param followsATestRuntime Whether every id connects to the one cluster of a test runtime
   */
  private void tellEachFactoryWhoSharesItsCluster(
      final Map<String, Camunda8AdapterConfiguration> configurationsByAdapterId,
      final boolean followsATestRuntime) {

    final Map<String, List<String>> idsByCluster = new LinkedHashMap<>();
    configurationsByAdapterId.forEach((
        adapterId,
        configuration) -> idsByCluster
            .computeIfAbsent(
                // a test runtime has one cluster, and every id connects to it
                followsATestRuntime
                    ? "the cluster of the test runtime"
                    : Camunda8InstanceIdentity.clusterIdentityOf(configuration),
                cluster -> new LinkedList<>())
            .add(adapterId));
    idsByCluster
        .values()
        .stream()
        .filter(adapterIds -> adapterIds.size() > 1)
        .forEach(adapterIds -> adapterIds
            .forEach(adapterId -> factories
                .get(adapterId)
                .sharesItsClusterWith(adapterIds
                    .stream()
                    .filter(other -> !other.equals(adapterId))
                    .toList())));

  }

  /**
   * The factory of one adapter id. Everything else in this adapter reaches a client through
   * it.
   *
   * @param adapterId The adapter ID
   * @return The client factory of the given adapter instance
   * @throws IllegalStateException If no Camunda 8 adapter of that id is configured. The
   *           id set always comes from the platform's core properties, so an unknown id
   *           points to a wiring bug
   */
  public Camunda8ClientFactory getFactory(
      final String adapterId) {

    final var factory = factories.get(adapterId);
    if (factory == null) {
      throw new IllegalStateException(
          "No Camunda 8 adapter with id '%s' is configured (configured ids of type camunda8: '%s')! "
              .formatted(adapterId, String.join("', '", factories.keySet()))
              + "The adapter-id set always comes from 'vanillabp.adapters.<id>.type' - check the wiring.");
    }
    return factory;

  }

  /**
   * Connects every adapter id to the cluster a test runtime hands over before a test method.
   *
   * @param connection Where that cluster answers, and with which credentials
   */
  public void connectToTheTestRuntime(
      final Camunda8TestRuntimeConnection connection) {

    factories
        .values()
        .forEach(factory -> factory.connectToTheTestRuntime(connection));

  }

  /**
   * Takes every adapter id off the cluster of the test runtime, after a test method.
   */
  public void disconnectFromTheTestRuntime() {

    RuntimeException failure = null;
    for (final var factory : factories.values()) {
      try {
        factory.disconnectFromTheTestRuntime();
      } catch (final RuntimeException e) {
        // the other adapter ids still have to leave the cluster
        if (failure == null) {
          failure = e;
        } else {
          failure.addSuppressed(e);
        }
      }
    }
    if (failure != null) {
      throw failure;
    }

  }

  @Override
  public void close() {

    factories
        .values()
        .forEach(Camunda8ClientFactory::close);

  }

}
