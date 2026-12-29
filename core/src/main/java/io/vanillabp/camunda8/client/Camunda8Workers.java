package io.vanillabp.camunda8.client;

import io.camunda.client.api.worker.JobWorker;
import io.camunda.client.api.worker.JobWorkerBuilderStep1;
import io.vanillabp.camunda8.observability.Camunda8Metrics;

/**
 * How a job worker of one Camunda 8 adapter id is set up, wherever it is opened.
 * <p>
 * What the ADAPTER level says is set on the CLIENT while the client is built:
 * <code>max-jobs-active</code>, <code>poll-interval</code>, <code>request-timeout</code>,
 * <code>stream-enabled</code>. So a worker inherits it. An environment variable can still
 * overrule it, and that is reported. This class adds what only a worker can carry: a value set
 * for a workflow module, a workflow or a task, the two timeouts of a job stream, the name, and
 * the job counters, which carry the job type. A value set on the worker wins over an
 * environment variable of the client.
 * <p>
 * It is public because an EXTENSION opens workers on the same cluster. A worker which the
 * extension built by hand is missing from what an operator reads. An operator looks at the
 * counters to see how much work is queued in front of the execution slots. A worker which
 * does not report them is not a quieter worker. It is an invisible one. By calling this, a
 * worker of an extension looks like a worker of the adapter.
 * <p>
 * The same goes for {@link #open}, which counts a worker of this adapter id. The workers
 * share the connection pool of one client. So a worker opened around this class is a
 * connection which nobody counts.
 */
public final class Camunda8Workers {

  private Camunda8Workers() {
  }

  /**
   * Applies the options every worker of an adapter id shares.
   * <p>
   * It only sets what the client does not carry. So it may be called on a builder which the
   * caller has already configured. The caller keeps configuring the returned builder, which
   * is the same object.
   *
   * @param builder The worker builder, with its job type and its handler already named
   * @param adapterId The adapter id whose worker this is. The counters are reported under
   *          it, so an operator reads which of two configured clusters is busy
   * @param jobType The job type the worker subscribes to, which the counters carry
   * @param configuration The configuration of that adapter id, as the adapter resolved it
   *          ({@code Camunda8ClientFactory#getConfiguration()})
   * @param metrics Where the counters go, or {@link Camunda8Metrics#NONE} where the
   *          application brought no Micrometer
   * @return The same builder
   */
  public static JobWorkerBuilderStep1.JobWorkerBuilderStep3 applyWorkerOptions(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final String adapterId,
      final String jobType,
      final Camunda8AdapterConfiguration configuration,
      final Camunda8Metrics metrics) {

    return applyWorkerOptions(
        builder, adapterId, jobType, Camunda8WorkerSettings.ofTheAdapter(adapterId, configuration), metrics);

  }

  /**
   * Applies the same options, with what the configuration says for the workflow module, the
   * workflow and the task this worker serves. An extension gets the settings from
   * {@code Camunda8ClientFactory#getWorkerSettingsResolver()}.
   * <p>
   * The name is set last. A caller which gave the worker a name keeps it only where nothing is
   * configured and this instance has no <code>WORKER_ID</code>.
   *
   * @param builder The worker builder, with its job type and its handler already named
   * @param adapterId The adapter id whose worker this is
   * @param jobType The job type the worker subscribes to
   * @param settings What the levels of the configuration say about this worker
   * @param metrics Where the counters go, or {@link Camunda8Metrics#NONE}
   * @return The same builder
   */
  public static JobWorkerBuilderStep1.JobWorkerBuilderStep3 applyWorkerOptions(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final String adapterId,
      final String jobType,
      final Camunda8WorkerSettings settings,
      final Camunda8Metrics metrics) {

    // the client's own counters. The client activates and hands over jobs long before the
    // core sees a delivery. So this is where the queue in front of the execution slots
    // becomes visible
    var result = builder.metrics(metrics.workerMetrics(adapterId, jobType));
    // the adapter level is the default of the client already. Setting it here again would take
    // its power from an environment variable
    final var maxJobsActive = settings.maxJobsActive().filter(Camunda8WorkerSettings.Value::belowTheAdapter);
    if (maxJobsActive.isPresent()) {
      result = result.maxJobsActive(maxJobsActive.get().value());
    }
    final var pollInterval = settings.pollInterval().filter(Camunda8WorkerSettings.Value::belowTheAdapter);
    if (pollInterval.isPresent()) {
      result = result.pollInterval(pollInterval.get().value());
    }
    final var requestTimeout = settings.requestTimeout().filter(Camunda8WorkerSettings.Value::belowTheAdapter);
    if (requestTimeout.isPresent()) {
      result = result.requestTimeout(requestTimeout.get().value());
    }
    final var streamEnabled = settings.streamEnabled().filter(Camunda8WorkerSettings.Value::belowTheAdapter);
    if (streamEnabled.isPresent()) {
      result = result.streamEnabled(streamEnabled.get().value());
    }
    // the client has no default for these two, so the adapter level is set here as well
    if (settings.streamTimeout().isPresent()) {
      result = result.streamTimeout(settings.streamTimeout().get().value());
    }
    if (settings.streamInactivityTimeout().isPresent()) {
      result = Camunda8StreamInactivity.apply(result, settings.streamInactivityTimeout().get().value());
    }
    final var name = settings
        .name()
        .map(Camunda8WorkerSettings.Value::value)
        .or(Camunda8WorkerId::ofThisInstance);
    return name.isPresent()
        ? result.name(name.get())
        : result;

  }

  /**
   * Opens this worker with a lease on every activation, where the application asked for one
   * and the release line has one.
   * <p>
   * It is NOT part of {@link #applyWorkerOptions}, on purpose. A worker which can ever serve
   * an asynchronous task must not lease. Such a task is completed in phase two by a
   * dispatcher which holds no token. Only the caller knows what its worker serves. The
   * adapter calls this for the workers which hold their job from the activation to the
   * answer.
   * <p>
   * An EXTENSION which opens listener workers of its own calls it for the same reason it
   * calls {@link #applyWorkerOptions}. Two components which lease the same job type with
   * different opinions cause the starvation the ratchet describes. The adapter's
   * configuration decides, not the extension's. Why there is no default, and what a lease
   * costs a rollback, is decision 36 in the repository's DECISIONS.md.
   *
   * @param builder The worker builder
   * @param configuration The configuration of that adapter id, as the adapter resolved it
   *          ({@code Camunda8ClientFactory#getConfiguration()})
   * @return The same builder
   */
  public static JobWorkerBuilderStep1.JobWorkerBuilderStep3 leaseTheActivations(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Camunda8AdapterConfiguration configuration) {

    return configuration.leasesItsJobs()
        ? Camunda8JobLease.leaseTheActivations(builder)
        : builder;

  }

  /**
   * Opens this worker with a lease where its own settings ask for one. It is the same as
   * {@link #leaseTheActivations(JobWorkerBuilderStep1.JobWorkerBuilderStep3, Camunda8AdapterConfiguration)}
   * with the levels below the adapter included.
   *
   * @param builder The worker builder
   * @param settings What the levels of the configuration say about this worker
   * @return The same builder
   */
  public static JobWorkerBuilderStep1.JobWorkerBuilderStep3 leaseTheActivations(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Camunda8WorkerSettings settings) {

    return settings.leasesItsJobs()
        ? Camunda8JobLease.leaseTheActivations(builder)
        : builder;

  }

  /**
   * Opens the worker this builder describes and counts it among the workers of its adapter
   * id.
   * <p>
   * Counting happens where a worker is OPENED, not where it is ordered. So every worker on
   * this client is in the number, no matter who wanted it. The adapter opens its own
   * workers through here. An EXTENSION which opens one on the same client calls it for the
   * same reason it calls {@link #applyWorkerOptions}. The workers share one connection pool.
   * A worker missing from the count is a connection missing from the sum which the adapter
   * compares with that pool (see {@link Camunda8WorkerConnections}). If the extension opens
   * its worker after the start is over, this also makes the check run a second time.
   * <p>
   * Pass the factory whose client this worker polls with. An extension which brings a
   * CLIENT OF ITS OWN has a pool of its own as well. Its workers are not this adapter's
   * business, and it opens them without coming through here.
   *
   * @param builder The worker builder, ready to open
   * @param clientFactory The factory of the adapter id whose client this worker polls with
   * @return The open worker, which the caller closes when it is done with it
   */
  public static JobWorker open(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Camunda8ClientFactory clientFactory) {

    return open(builder, clientFactory, null);

  }

  /**
   * Opens the worker and counts it, together with how long its activation request waits at the
   * cluster. A shutdown has to wait for the longest of these requests.
   *
   * @param builder The worker builder, ready to open
   * @param clientFactory The factory of the adapter id whose client this worker polls with
   * @param settings What the levels of the configuration say about this worker, or
   *          <code>null</code> where it uses the request timeout of the client
   * @return The open worker, which the caller closes when it is done with it
   */
  public static JobWorker open(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Camunda8ClientFactory clientFactory,
      final Camunda8WorkerSettings settings) {

    final var worker = builder.open();
    clientFactory.aWorkerWasOpened(
        worker,
        settings == null
            ? null
            : settings
                .requestTimeout()
                .filter(Camunda8WorkerSettings.Value::belowTheAdapter)
                .map(Camunda8WorkerSettings.Value::value)
                .orElse(null));
    return worker;

  }

}
