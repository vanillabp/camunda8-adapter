package io.vanillabp.camunda8.client;

import io.vanillabp.integration.spi.observability.TrailStep;

/**
 * The steps this adapter takes besides the ones every adapter takes
 * ({@link io.vanillabp.integration.spi.observability.BpmsStep}). They say what the adapter made
 * of an answer of the cluster.
 */
public enum Camunda8Step implements TrailStep {

  /**
   * The cluster refused a call for a reason which passes, and the adapter is about to send the
   * same call again. The line names the attempt and the pause before it.
   */
  REPEATING_CALL,

  /**
   * The outcome of a job came too late. The cluster no longer holds the job, or somebody else
   * holds it, or its workflow is suspended. The adapter goes on without an error.
   */
  OUTCOME_CAME_TOO_LATE,

  /**
   * The application is going down, so the adapter tells the cluster nothing about a job which
   * did not finish. The cluster hands the job out again when its lock ends.
   */
  JOB_LEFT_TO_ITS_LOCK

}
