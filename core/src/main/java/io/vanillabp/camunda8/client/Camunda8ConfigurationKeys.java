package io.vanillabp.camunda8.client;

import java.util.List;
import java.util.stream.Stream;

import io.vanillabp.camunda8.deployment.Camunda8DeploymentService;
import io.vanillabp.integration.adapter.spi.AdapterConfigurationKeys;

/**
 * Names every key this adapter reads below its adapter ids. Both platform modules publish it as
 * a bean, and the platform ends the start for a key which stands below the id of another
 * adapter type.
 * <p>
 * The list names every key the overlays of the two platforms bind, also the ones which are bound
 * only to end the start with a message of their own, such as <code>fetch-variables</code>. If
 * only another adapter named such a key, the platform would send the reader there. A test per
 * platform compares the list with the overlay at all four levels, so a new key belongs here as
 * well.
 */
public final class Camunda8ConfigurationKeys {

  /**
   * The keys which are bound at the adapter, a workflow module, a workflow and a task.
   */
  private static final String[] AT_EVERY_LEVEL = {
      "job-timeout", "retry-backoff", "report-errors-as-stack-trace", "allow-connectors", "allow-listeners", "fetch-variables", Camunda8WorkerKeys.MAX_JOBS_ACTIVE, Camunda8WorkerKeys.POLL_INTERVAL, Camunda8WorkerKeys.REQUEST_TIMEOUT, Camunda8WorkerKeys.STREAM_ENABLED, Camunda8WorkerKeys.STREAM_TIMEOUT, Camunda8WorkerKeys.STREAM_INACTIVITY_TIMEOUT, Camunda8WorkerKeys.JOB_LEASE, Camunda8WorkerKeys.NAME
  };

  /**
   * The keys which are bound at the adapter only.
   */
  private static final String[] AT_THE_ADAPTER = {
      "mode", "rest-address", "grpc-address", "prefer-rest-over-grpc", "cluster-id", "region", "client-id", "client-secret", "accept-unscoped-identifiers", "async-task-lock-renewal", "async-task-timeout", "async-task-max-age-action", "shutdown-grace", "health-timeout", "startup-wait", "workflow-visibility-timeout", "ended-workflow-visibility-timeout", "aggregate-id-as-business-id", "probe-open-user-tasks", "worker-threads", "worker-threads-bound", "max-message-size", "keep-alive", "connect-timeout", "max-http-connections", "override-authority", "auth.method", "auth.username", "auth.password", "auth.client-id", "auth.client-secret", "auth.authorization-server-url", "auth.audience", "auth.scope", "auth.credentials-cache-path", "auth.connect-timeout", "auth.read-timeout", "auth.keystore-path", "auth.keystore-password", "auth.keystore-key-password", "auth.truststore-path", "auth.truststore-password", "auth.ca-certificate-path", "mtls.cert-path", "mtls.key-path", "mtls.cert", "mtls.key", "mtls.key-passphrase", "mtls.keystore-path", "mtls.keystore-password", "mtls.keystore-key-password", "mtls.ca-path", "mtls.ca", "mtls.truststore-path", "mtls.truststore-password"
  };

  private static final String TENANT_ID = "tenant-id";

  private Camunda8ConfigurationKeys() {
  }

  /**
   * The keys of the adapter type <code>camunda8</code>.
   *
   * @return The object a platform module publishes as a bean
   */
  public static AdapterConfigurationKeys ofThisAdapter() {

    return AdapterConfigurationKeys
        .of(
            Camunda8DeploymentService.ADAPTER_TYPE,
            Stream
                .of(
                    AdapterConfigurationKeys.atEveryLevel(AT_EVERY_LEVEL),
                    AdapterConfigurationKeys.atTheAdapter(AT_THE_ADAPTER),
                    AdapterConfigurationKeys.atTheAdapter(TENANT_ID),
                    AdapterConfigurationKeys.atAWorkflowModule(TENANT_ID))
                .flatMap(List::stream)
                .toList());

  }

}
