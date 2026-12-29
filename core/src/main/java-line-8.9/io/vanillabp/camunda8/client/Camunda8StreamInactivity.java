package io.vanillabp.camunda8.client;

import java.time.Duration;

import io.camunda.client.api.worker.JobWorkerBuilderStep1;

/**
 * Hands a worker how long its job stream may bring no job before the client opens it again. This is
 * the 8.9 variant, and the client of this line has no such setting. The clients of the 8.10 line
 * and later have it. The key is accepted here and ignored, and the start says so in one line.
 */
final class Camunda8StreamInactivity {

  private Camunda8StreamInactivity() {
  }

  /**
   * Whether the client of this release line can open a stream again which brings no job.
   *
   * @return <code>false</code>: this client opens a stream again only at its stream timeout
   */
  static boolean supportedByThisLine() {

    return false;

  }

  /**
   * Would set the inactivity timeout, which the client of this line cannot do.
   *
   * @param builder The worker builder
   * @param streamInactivityTimeout The configured timeout
   * @return The same builder, unchanged
   */
  static JobWorkerBuilderStep1.JobWorkerBuilderStep3 apply(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Duration streamInactivityTimeout) {

    return builder;

  }

}
