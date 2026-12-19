package io.vanillabp.camunda8.loadtest;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.vanillabp.loadharness.FixedWork;
import io.vanillabp.loadharness.LoadAggregate;
import io.vanillabp.loadharness.LoadAggregates;
import io.vanillabp.loadharness.LoadApplication;
import io.vanillabp.loadharness.LoadDriver;
import io.vanillabp.loadharness.LoadProcess;
import io.vanillabp.loadharness.StatementCounter;

/**
 * Runs the fixed work of the platform's load run against a real cluster.
 * <p>
 * The driver of the platform plays the BPMS: it hears every phase-two call of the double and
 * hands in the next step itself. Here the cluster runs the model, and the job workers of the
 * adapter deliver the tasks. So this driver only does what an application does. It starts
 * the workflows, it completes the task which the application completes later once that task
 * was delivered, and it correlates the message. A workflow is done when its
 * <code>&#64;WorkflowEnded</code> method ran.
 * <p>
 * It keeps the rest of the shape of the platform's driver. The work runs on the same number
 * of slots, with the same number of workflows per slot at the same time, and it counts the
 * statements of the same operations in the same way. One count stays empty: a task is
 * delivered on a thread of the Camunda client, and the harness can only count the statements
 * of work it runs itself. So <code>statements.task</code> is 0 in every row of this
 * repository. It is the same on both sides, so it never turns a week red.
 * <p>
 * The phase-two delay of the work is not used. The cluster answers as fast as it answers.
 */
public class ClusterLoadDriver extends LoadDriver {

  private static final Logger log = LoggerFactory.getLogger(ClusterLoadDriver.class);

  private final LoadAggregates aggregates;

  private final AtomicInteger runs = new AtomicInteger();

  private volatile Run current;

  /**
   * A driver for the aggregates of the given store.
   *
   * @param aggregates Where the aggregates of the load process live. The driver forgets the
   *          aggregate of a workflow which ended
   */
  public ClusterLoadDriver(
      final LoadAggregates aggregates) {

    super(aggregates);
    this.aggregates = aggregates;

  }

  @Override
  public WorkResult run(
      final LoadApplication application,
      final FixedWork work,
      final Duration timeout) {

    final var run = new Run(runs.incrementAndGet(), application, work);
    current = run;
    final var started = System.nanoTime();
    final var deadline = started + timeout.toNanos();
    try {
      for (var index = 0; index < work.workflows(); index++) {
        if (!run.inFlight.tryAcquire(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
          break;
        }
        final var aggregateId = "run%d-workflow%d".formatted(run.number, index);
        run.submit(aggregateId, () -> run.start(aggregateId));
      }
      final var finished = run.done.await(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
      final var wallTime = Duration.ofNanos(System.nanoTime() - started);
      if (!finished) {
        log
            .warn(
                "The load run gave up after {}: {} of {} workflows did not finish",
                timeout,
                run.done.getCount(),
                work.workflows());
      }
      return new WorkResult(
          work, wallTime, Map
              .of(
                  Operation.START, List.copyOf(run.statements.get(Operation.START)),
                  Operation.TASK, List.of(),
                  Operation.COMPLETION, List.copyOf(run.statements.get(Operation.COMPLETION)),
                  Operation.CORRELATION, List.copyOf(
                      run.statements.get(Operation.CORRELATION))), run.failures.get() + (int) run.done.getCount());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("The load run was interrupted", e);
    } finally {
      run.slots.shutdownNow();
      current = null;
    }

  }

  /**
   * The task which the application completes later was delivered, and its id is saved.
   *
   * @param aggregateId The id of the workflow aggregate
   */
  void waitTaskDelivered(
      final String aggregateId) {

    final var run = runOf(aggregateId);
    if (run == null) {
      return;
    }
    run.submit(aggregateId, () -> run.completeAndCorrelate(aggregateId));

  }

  /**
   * A workflow ended.
   *
   * @param aggregateId The id of the workflow aggregate
   */
  void workflowEnded(
      final String aggregateId) {

    final var run = runOf(aggregateId);
    if (run == null) {
      return;
    }
    run.finish(aggregateId);

  }

  /**
   * The run which a workflow belongs to. A workflow of an earlier run, or a second report of
   * a workflow which ended, belongs to none and is ignored. The cluster may deliver a job
   * twice, so a second report is no error.
   */
  private Run runOf(
      final String aggregateId) {

    final var run = current;
    if ((run == null) || !run.running.containsKey(aggregateId)) {
      return null;
    }
    return run;

  }

  private final class Run {

    private final int number;

    private final LoadApplication application;

    private final ThreadPoolExecutor slots;

    private final CountDownLatch done;

    private final Map<String, Boolean> running = new ConcurrentHashMap<>();

    private final Map<Operation, Queue<Long>> statements = new ConcurrentHashMap<>();

    private final AtomicInteger failures = new AtomicInteger();

    private final Semaphore inFlight;

    private Run(
        final int number,
        final LoadApplication application,
        final FixedWork work) {

      this.number = number;
      this.application = application;
      this.done = new CountDownLatch(work.workflows());
      this.inFlight = new Semaphore(work.slots() * WORKFLOWS_PER_SLOT);
      for (final var operation : Operation.values()) {
        statements.put(operation, new ConcurrentLinkedQueue<>());
      }
      final var threads = new AtomicInteger();
      this.slots = new ThreadPoolExecutor(
          work.slots(), work.slots(), 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), runnable -> {
            final var thread = new Thread(runnable, "load-slot-%d-%d".formatted(number, threads.incrementAndGet()));
            thread.setDaemon(true);
            return thread;
          });

    }

    private void submit(
        final String aggregateId,
        final Runnable action) {

      slots.execute(() -> {
        try {
          action.run();
        } catch (RuntimeException e) {
          fail(aggregateId, e);
        }
      });

    }

    private void start(
        final String aggregateId) {

      running.put(aggregateId, Boolean.TRUE);
      final var counted = StatementCounter
          .count(() -> application
              .inTransaction(() -> application.processService().startWorkflow(new LoadAggregate(aggregateId))));
      statements.get(Operation.START).add(counted.statements());

    }

    /**
     * Completes the task and then correlates the message, one after the other on the same
     * slot. The platform's driver correlates once the double heard the completion. The
     * cluster says nothing comparable to the application. It keeps a message which comes
     * before the workflow waits for it, so the correlation does not have to wait.
     */
    private void completeAndCorrelate(
        final String aggregateId) {

      final var completion = StatementCounter.count(() -> application.inTransaction(() -> {
        final var aggregate = aggregates.loadById(aggregateId);
        return application.processService().completeTask(aggregate, aggregate.getWaitTaskId());
      }));
      statements.get(Operation.COMPLETION).add(completion.statements());
      final var correlation = StatementCounter.count(() -> application.inTransaction(() -> application
          .processService()
          .correlateMessage(aggregates.loadById(aggregateId), LoadProcess.MESSAGE)));
      statements.get(Operation.CORRELATION).add(correlation.statements());

    }

    private void finish(
        final String aggregateId) {

      if (running.remove(aggregateId) != null) {
        aggregates.forget(aggregateId);
        done.countDown();
        inFlight.release();
      }

    }

    private void fail(
        final String aggregateId,
        final Throwable failure) {

      log.warn("The load work of workflow '{}' failed", aggregateId, failure);
      failures.incrementAndGet();
      if (running.remove(aggregateId) != null) {
        done.countDown();
        inFlight.release();
      }

    }

  }

}
