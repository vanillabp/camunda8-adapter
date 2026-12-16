package io.vanillabp.camunda8.test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * Lets a condition be asked no more often than a given interval.
 * <p>
 * The tests wait with {@code Await.until} of test-utils, and that method checks its condition
 * every 100 milliseconds. Many conditions of these tests ask the cluster: its search API, a job
 * activation, or an endpoint of the application under test. Their own loops asked every 200 to
 * 1000 milliseconds. Asking ten times a second instead puts load on the cluster and on its
 * exporter, and the export is often the very thing the test waits for. So such a wait wraps its
 * condition here and keeps the interval it had.
 */
public final class Asking {

  private Asking() {
  }

  /**
   * Wraps a condition so that it is asked at once and after that at most once per interval.
   * A check which comes earlier answers {@code false} without asking. That is the answer the
   * condition gave last time, because a wait ends at its first {@code true}.
   *
   * @param interval The shortest time between two questions
   * @param condition The condition to ask
   * @return A condition to hand to {@code Await.until}. It keeps a clock of its own, so use it
   *         for one wait only.
   */
  public static BooleanSupplier atMostEvery(
      final Duration interval,
      final BooleanSupplier condition) {

    final var nextQuestionAt = new AtomicLong(System.nanoTime());
    return () -> {
      final var now = System.nanoTime();
      if (now - nextQuestionAt.get() < 0) {
        return false;
      }
      nextQuestionAt.set(now + interval.toNanos());
      return condition.getAsBoolean();
    };

  }

}
