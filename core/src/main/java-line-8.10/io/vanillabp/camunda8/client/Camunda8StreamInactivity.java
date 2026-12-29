package io.vanillabp.camunda8.client;

import java.time.Duration;

import io.camunda.client.api.worker.JobWorkerBuilderStep1;

/**
 * Hands a worker how long its job stream may bring no job before the client opens it again. This is
 * the 8.10 variant, and the client of this line has the setting. Without the key the client opens
 * a stream again after ten minutes without a job.
 */
final class Camunda8StreamInactivity {

  private Camunda8StreamInactivity() {
  }

  /**
   * Whether the client of this release line can open a stream again which brings no job.
   *
   * @return <code>true</code>: the client of this line has it
   */
  static boolean supportedByThisLine() {

    return true;

  }

  /**
   * Sets the inactivity timeout on the worker.
   *
   * @param builder The worker builder
   * @param streamInactivityTimeout The configured timeout
   * @return The same builder
   */
  static JobWorkerBuilderStep1.JobWorkerBuilderStep3 apply(
      final JobWorkerBuilderStep1.JobWorkerBuilderStep3 builder,
      final Duration streamInactivityTimeout) {

    return builder.streamInactivityTimeout(streamInactivityTimeout);

  }

}
