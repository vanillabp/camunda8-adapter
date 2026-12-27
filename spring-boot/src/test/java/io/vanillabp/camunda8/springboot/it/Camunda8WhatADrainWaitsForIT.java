package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.worker.JobWorker;
import io.vanillabp.camunda8.springboot.Measurement;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.camunda8.test.ClusterUnderTest;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * How long a shutdown has to wait for the workers of one client to be released, compared to
 * the number of workers and the size of the connection pool.
 * <p>
 * The drain of this adapter waits until every closed worker reports itself closed. The reason
 * is an activation request which is still parked at the cluster when the client goes down. It
 * keeps the first job created afterwards until the job's lock expires. Closing a worker does
 * not cancel the request it has in flight. So the wait cannot be shorter than one
 * {@code request-timeout}. That much was known. Nobody knew what happens when there are more
 * workers than connections. The extra workers have their request queued in the client, not
 * yet at the cluster. The queued request goes out when a connection frees. Then it parks for
 * a whole request timeout of its own. So the minimum wait grows in rounds of the pool. A grace
 * which covers one round gives up halfway through the second.
 * <p>
 * <b>How it is measured.</b> A raw client with a small pool, job types which nothing ever
 * produces, and one case per number of workers: half a pool, a full pool, two pools and three
 * pools. The workers get enough time for every round to have gone out once. Then all of them
 * are closed in one go, and the clock runs until the last one reports {@code isClosed()}. That
 * is exactly what {@code Camunda8Drain#awaitQuiet} waits for, without an application around
 * it.
 * <p>
 * The pool is small on purpose. The RATIO of workers to connections decides. A pool of 100
 * would need three hundred workers for the third round, and a quarter of an hour of request
 * timeouts to measure them.
 * <p>
 * Each case is read once. The reading is a duration of some seconds, and the rounds are ten
 * seconds apart. A second run of the same case moves the reading only by the phase in which
 * the close happened to fall. A repetition would not average out anything else.
 * <p>
 * The README has the numbers which this produced, together with the machine they were taken
 * on, in the section "How many workers an application opens, and what one costs".
 * <p>
 * It asserts one thing, and the startup check rests on it: a client whose workers fill
 * several rounds of its pool needs more than one request timeout to be released. People stop
 * reading a measurement which fails a build because a machine was slow. So the rest is
 * reported and asserted nowhere.
 * <p>
 * The measurement took two and a half minutes and runs only in the nightly matrix, see
 * {@link Measurement}. The property it holds is a promise, so every build checks it in
 * {@link #workersBeyondThePoolTakeMoreThanOneRequestTimeout()}. That case fills three rounds
 * of a pool of three connections, with a short request timeout. The rounds are a ratio of
 * workers to connections, so a smaller pool and a shorter wait show the same thing in a few
 * seconds.
 * <p>
 * A case waits three request timeouts per round of the pool at most. Then it fails and names
 * the workers which still do not report themselves closed. A drain has a grace period, but this
 * test has none, and without a limit such a worker would keep it waiting forever.
 * <p>
 * The class is skipped when Docker is unavailable
 * ({@code @Testcontainers(disabledWithoutDocker = true)}).
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8WhatADrainWaitsForIT extends TestOnTheSharedCluster {

  /**
   * The pool which every case of this class gives its client. It is small, so three rounds of
   * it are ninety workers and not three hundred. And it is still far above the one or two
   * connections which the client uses for an ordinary command.
   */
  private static final int MAX_HTTP_CONNECTIONS = 30;

  /**
   * How long a worker's activation request waits at the cluster. It is the client's own
   * default, and every number below is read in this unit.
   */
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

  /**
   * A client of one case: the size of its connection pool and how long an activation request
   * of its workers waits at the cluster.
   *
   * @param connections The size of the pool
   * @param requestTimeout How long a request waits
   */
  private record Pool(
                      int connections,
                      Duration requestTimeout) {
  }

  /** The client of the measurement. */
  private static final Pool MEASURED = new Pool(MAX_HTTP_CONNECTIONS, REQUEST_TIMEOUT);

  /**
   * The client of the cheap case which every build runs. Three connections and a request
   * timeout of two seconds: nine workers then fill three rounds, and the case is over in
   * seconds.
   */
  private static final Pool SMALL = new Pool(3, Duration.ofSeconds(2));

  @Test
  @DisplayName("Workers which fill three rounds of the pool take more than one request timeout to be released")
  public void workersBeyondThePoolTakeMoreThanOneRequestTimeout() throws Exception {

    final var measured = new ArrayList<String>();
    final var workers = 3 * SMALL.connections();

    final var released = howLongTheWorkersTakeToBeReleased(SMALL, workers, roundsOfThePool(SMALL, workers), measured);

    assertTrue(
        released.compareTo(SMALL.requestTimeout()) > 0,
        theReleaseIsSupposedToTakeLonger(released, SMALL.requestTimeout(), measured));

  }

  /**
   * How many workers each case opens, as a multiple of the pool: half of it, all of it, twice
   * and three times. With half a pool nothing queues. The three cases above it are the rounds.
   */
  private static final double[] CASES = {
      0.5, 1.0, 2.0, 3.0
  };

  @Test
  @Measurement
  @DisplayName("How long the workers of a client take to be released, per round of its pool")
  public void whatADrainWaitsFor(
      final TestReporter reporter) throws Exception {

    final var measured = new ArrayList<String>();
    final var releasedAfter = new ArrayList<Duration>();

    for (final var multipleOfThePool : CASES) {
      final var workers = (int) Math.round(multipleOfThePool * MAX_HTTP_CONNECTIONS);
      final var rounds = roundsOfThePool(MEASURED, workers);
      releasedAfter.add(howLongTheWorkersTakeToBeReleased(MEASURED, workers, rounds, measured));
    }

    measured
        .add("conditions: cluster %s, client pool %d, request timeout %s, %d processors"
            .formatted(
                ClusterUnderTest.image(),
                Integer.valueOf(MAX_HTTP_CONNECTIONS),
                REQUEST_TIMEOUT,
                Integer.valueOf(Runtime.getRuntime().availableProcessors())));
    report(reporter, measured);

    // the startup check rests on this property. Workers which fill more than one round of the
    // pool cannot be released within one request timeout. So a grace sized for one round is
    // too short for them
    final var threeRounds = releasedAfter.getLast();
    assertTrue(
        threeRounds.compareTo(REQUEST_TIMEOUT) > 0,
        theReleaseIsSupposedToTakeLonger(threeRounds, REQUEST_TIMEOUT, measured));

  }

  /**
   * The message of a run in which three rounds of the pool were released within one request
   * timeout.
   */
  private static String theReleaseIsSupposedToTakeLonger(
      final Duration threeRounds,
      final Duration requestTimeout,
      final List<String> measured) {

    return "Workers which fill three rounds of the connection pool are supposed to need more than one "
        + "request timeout to be released: the requests of the second and the third round are queued "
        + "in the client, they go out when a connection frees, and closing a worker does not cancel "
        + "them. That is why this adapter holds the shutdown grace against the number of workers and "
        + "not against the request timeout alone. This run released them after "
        + threeRounds
        + ", which is within the "
        + requestTimeout
        + " one round costs, so either the client stopped queueing such a request or it now cancels "
        + "it on close - both of which would make the startup check wrong. What was measured: "
        + String.join(" | ", measured);

  }

  /**
   * How many rounds of the pool the workers of a client fill. The startup check uses the same
   * model: the first round has a connection, and every further round waits for one to free.
   *
   * @param pool The client
   * @param workers How many workers are open
   * @return The number of rounds, at least one
   */
  private static int roundsOfThePool(
      final Pool pool,
      final int workers) {

    return Math.max(1, ((workers + pool.connections()) - 1) / pool.connections());

  }

  /**
   * Opens one case and lets it settle. Then it closes every worker at once, and measures how
   * long the last one takes to report itself closed.
   *
   * @param pool The client of the case
   * @param workers How many workers to open
   * @param rounds How many rounds of the pool those workers fill
   * @param measured Where the line of this case goes
   * @return How long the workers took to be released
   */
  private Duration howLongTheWorkersTakeToBeReleased(
      final Pool pool,
      final int workers,
      final int rounds,
      final List<String> measured) throws Exception {

    final var open = new ArrayList<JobWorker>();
    try (final var client = client(pool)) {

      // the client has talked to the cluster once before any worker is opened. So the
      // workers do not wait for the connection which an ordinary command uses
      client.newTopologyRequest().send().join();

      for (var i = 0; i < workers; ++i) {
        open.add(aWorkerNothingEverFeeds(client, pool, i));
      }
      // every round of requests has to have gone out at least once. Otherwise the case
      // measures workers which never had a connection, not workers which have one
      TimeUnit.MILLISECONDS
          .sleep((rounds * pool.requestTimeout().toMillis()) + pool.requestTimeout().dividedBy(2).toMillis());

      final var closedAt = System.nanoTime();
      open.forEach(JobWorker::close);
      final var deadline = closedAt + longestWaitForTheRelease(pool, rounds).toNanos();
      while (!open.stream().allMatch(JobWorker::isClosed)) {
        if (System.nanoTime() >= deadline) {
          fail(theWorkersWhichStayedOpen(open, pool, workers, rounds, measured));
        }
        TimeUnit.MILLISECONDS.sleep(50);
      }
      final var released = Duration.ofNanos(System.nanoTime() - closedAt);

      measured
          .add("%d workers on a pool of %d (%d round(s) of it): released after %d ms, which is %.2f request timeouts"
              .formatted(
                  Integer.valueOf(workers),
                  Integer.valueOf(pool.connections()),
                  Integer.valueOf(rounds),
                  Long.valueOf(released.toMillis()),
                  Double.valueOf((double) released.toMillis() / pool.requestTimeout().toMillis())));
      return released;

    } finally {
      open.forEach(JobWorker::close);
    }

  }

  /**
   * How long one case waits for its workers to be released before it gives up. Each round of
   * the pool costs about one request timeout. Three of them per round leave room for a slow
   * machine, and still end a case which would otherwise wait forever.
   *
   * @param pool The client of the case
   * @param rounds How many rounds of the pool the workers fill
   * @return The longest wait
   */
  private static Duration longestWaitForTheRelease(
      final Pool pool,
      final int rounds) {

    return pool.requestTimeout().multipliedBy(3L * rounds);

  }

  /**
   * The failure of a case whose workers were not all released in time. It names each worker
   * which still says it is not closed.
   *
   * @param open The workers of the case, in the order they were opened
   * @param pool The client of the case
   * @param workers How many workers the case opened
   * @param rounds How many rounds of the pool those workers fill
   * @param measured What the cases before this one measured
   * @return The message
   */
  private static String theWorkersWhichStayedOpen(
      final List<JobWorker> open,
      final Pool pool,
      final int workers,
      final int rounds,
      final List<String> measured) {

    final var stayedOpen = new ArrayList<String>();
    for (var i = 0; i < open.size(); ++i) {
      if (!open.get(i).isClosed()) {
        stayedOpen.add(nameOfWorker(i));
      }
    }
    return ("%d of %d workers on a pool of %d (%d round(s) of it) did not report themselves closed within %s "
        + "after they were closed: %s. A worker reports itself closed only when its last activation "
        + "request came back, with jobs, without jobs or with an error, and nothing of it is running "
        + "any more. So each of these workers still waits for a request, or the client lost track of one. "
        + "What the cases before measured: %s")
        .formatted(
            Integer.valueOf(stayedOpen.size()),
            Integer.valueOf(workers),
            Integer.valueOf(pool.connections()),
            Integer.valueOf(rounds),
            longestWaitForTheRelease(pool, rounds),
            String.join(", ", stayedOpen),
            measured.isEmpty()
                ? "nothing, this was the first case"
                : String.join(" | ", measured));

  }

  private static String nameOfWorker(
      final int number) {

    return "what-a-drain-waits-for-%d".formatted(Integer.valueOf(number));

  }

  private JobWorker aWorkerNothingEverFeeds(
      final CamundaClient client,
      final Pool pool,
      final int number) {

    return client
        .newWorker()
        .jobType("whatADrainWaitsFor-%d".formatted(Integer.valueOf(number)))
        // nothing ever produces these job types. So no handler of this class ever runs, and
        // the test times a worker which waits
        .handler((
            jobClient,
            job) -> {
        })
        .timeout(Duration.ofMinutes(1))
        .requestTimeout(pool.requestTimeout())
        .name(nameOfWorker(number))
        .open();

  }

  private CamundaClient client(
      final Pool pool) {

    return CamundaClient
        .newClientBuilder()
        .preferRestOverGrpc(true)
        .restAddress(URI.create(restAddress()))
        .grpcAddress(URI.create(grpcAddress()))
        .maxHttpConnections(pool.connections())
        .defaultRequestTimeout(pool.requestTimeout())
        .build();

  }

  /**
   * Puts the measurement where it can be read after a build: into the test report of the
   * runner or of an IDE, and into a file of its own. The console output of a test which
   * passes is suppressed.
   *
   * @param reporter The JUnit reporter
   * @param measured What was read, one line per case
   */
  private static void report(
      final TestReporter reporter,
      final List<String> measured) {

    final var text = String.join(System.lineSeparator(), measured);
    reporter.publishEntry("what-a-drain-waits-for", text);
    try {
      Files.writeString(
          Path.of("target", "what-a-drain-waits-for.txt"),
          text + System.lineSeparator());
    } catch (final IOException e) {
      throw new UncheckedIOException("Cannot write down what was measured", e);
    }

  }

}
