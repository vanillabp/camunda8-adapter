package io.vanillabp.camunda8.client;

import java.time.Duration;

/**
 * What ONE level of the configuration says about the workers of an adapter id. That is one
 * section <code>adapters.&lt;id&gt;</code>: the one of the adapter, or one below a workflow
 * module, a workflow or a task.
 * <p>
 * The platform modules read their own configuration source and build this from it. A value is
 * <code>null</code> where the level says nothing. {@link Camunda8WorkerSettings} makes one
 * answer per worker out of the levels.
 *
 * @param level Which level this is
 * @param section The path of the section as it is written, such as
 *          <code>vanillabp.adapters.c8</code>. A message names a key with it
 * @param maxJobsActive How many jobs one worker may hold at the same time
 * @param pollInterval How long a worker waits between two activation requests
 * @param requestTimeout How long an activation request waits at the cluster
 * @param streamEnabled Whether the cluster pushes jobs to the worker
 * @param streamTimeout How long a job stream stays open before the client opens it again
 * @param streamInactivityTimeout How long a job stream may bring no job before the client
 *          opens it again
 * @param jobLease Whether the worker leases its activations
 * @param name The worker name which Operate shows next to a job. A blank name says nothing
 */
public record Camunda8WorkerKeys(
                                 Level level,
                                 String section,
                                 Integer maxJobsActive,
                                 Duration pollInterval,
                                 Duration requestTimeout,
                                 Boolean streamEnabled,
                                 Duration streamTimeout,
                                 Duration streamInactivityTimeout,
                                 Camunda8AdapterConfiguration.JobLease jobLease,
                                 String name) {

  /**
   * The last step of the key for {@link #maxJobsActive()}.
   */
  public static final String MAX_JOBS_ACTIVE = "max-jobs-active";

  /**
   * The last step of the key for {@link #pollInterval()}.
   */
  public static final String POLL_INTERVAL = "poll-interval";

  /**
   * The last step of the key for {@link #requestTimeout()}.
   */
  public static final String REQUEST_TIMEOUT = "request-timeout";

  /**
   * The last step of the key for {@link #streamEnabled()}.
   */
  public static final String STREAM_ENABLED = "stream-enabled";

  /**
   * The last step of the key for {@link #streamTimeout()}.
   */
  public static final String STREAM_TIMEOUT = "stream-timeout";

  /**
   * The last step of the key for {@link #streamInactivityTimeout()}.
   */
  public static final String STREAM_INACTIVITY_TIMEOUT = "stream-inactivity-timeout";

  /**
   * The last step of the key for {@link #jobLease()}.
   */
  public static final String JOB_LEASE = "job-lease";

  /**
   * The last step of the key for {@link #name()}.
   */
  public static final String NAME = "name";

  /**
   * The levels a worker setting is read at. A later one is more specific and wins.
   */
  public enum Level {
    /**
     * <code>vanillabp.adapters.&lt;id&gt;</code>
     */
    ADAPTER,
    /**
     * <code>vanillabp.workflow-modules.&lt;m&gt;.adapters.&lt;id&gt;</code>
     */
    WORKFLOW_MODULE,
    /**
     * <code>vanillabp.workflow-modules.&lt;m&gt;.workflows.&lt;w&gt;.adapters.&lt;id&gt;</code>
     */
    WORKFLOW,
    /**
     * <code>vanillabp.workflow-modules.&lt;m&gt;.workflows.&lt;w&gt;.tasks.&lt;t&gt;.adapters.&lt;id&gt;</code>
     */
    TASK
  }

  /**
   * The full name of a key of this section, as the developer writes it.
   *
   * @param lastStep The last step of the key
   * @return The key
   */
  public String keyOf(
      final String lastStep) {

    return "%s.%s".formatted(section, lastStep);

  }

  /**
   * The section of a workflow module.
   *
   * @param workflowModuleId The workflow module ID
   * @param adapterId The adapter ID
   * @return The path of the section
   */
  public static String sectionOfAWorkflowModule(
      final String workflowModuleId,
      final String adapterId) {

    return "vanillabp.workflow-modules.%s.adapters.%s".formatted(workflowModuleId, adapterId);

  }

  /**
   * The section of a workflow.
   *
   * @param workflowModuleId The workflow module ID
   * @param bpmnProcessId The PLAIN BPMN process ID
   * @param adapterId The adapter ID
   * @return The path of the section
   */
  public static String sectionOfAWorkflow(
      final String workflowModuleId,
      final String bpmnProcessId,
      final String adapterId) {

    return "vanillabp.workflow-modules.%s.workflows.%s.adapters.%s"
        .formatted(workflowModuleId, bpmnProcessId, adapterId);

  }

  /**
   * The section of a task.
   *
   * @param workflowModuleId The workflow module ID
   * @param bpmnProcessId The PLAIN BPMN process ID
   * @param taskDefinition The PLAIN task definition
   * @param adapterId The adapter ID
   * @return The path of the section
   */
  public static String sectionOfATask(
      final String workflowModuleId,
      final String bpmnProcessId,
      final String taskDefinition,
      final String adapterId) {

    return "vanillabp.workflow-modules.%s.workflows.%s.tasks.%s.adapters.%s"
        .formatted(workflowModuleId, bpmnProcessId, taskDefinition, adapterId);

  }

}
