package io.vanillabp.camunda8.wiring;

import io.vanillabp.camunda8.client.Camunda8WorkerSettings;

/**
 * Resolves the settings of a worker. The platform modules implement it on top of the
 * configuration overlay of the adapter. For each setting the most specific value wins, across
 * the four levels (task &gt; workflow &gt; workflow module &gt; adapter):
 *
 * <pre>
 * vanillabp.adapters.&lt;id&gt;.&lt;key&gt;
 * vanillabp.workflow-modules.&lt;m&gt;.adapters.&lt;id&gt;.&lt;key&gt;
 * vanillabp.workflow-modules.&lt;m&gt;.workflows.&lt;w&gt;.adapters.&lt;id&gt;.&lt;key&gt;
 * vanillabp.workflow-modules.&lt;m&gt;.workflows.&lt;w&gt;.tasks.&lt;taskDefinition&gt;.adapters.&lt;id&gt;.&lt;key&gt;
 * </pre>
 *
 * The keys are the ones of {@link io.vanillabp.camunda8.client.Camunda8WorkerKeys}. The
 * <code>job-timeout</code> has a resolver of its own, {@link Camunda8JobTimeoutResolver}.
 */
@FunctionalInterface
public interface Camunda8WorkerSettingsResolver {

  /**
   * The settings of a worker which serves this task.
   *
   * @param workflowModuleId The workflow module ID
   * @param bpmnProcessId The PLAIN BPMN process ID
   * @param taskDefinition The PLAIN task definition, or <code>null</code> for a worker which
   *          serves no task, like the one for the end of a workflow. Then the workflow is the
   *          most specific level
   * @return The settings, never <code>null</code>
   */
  Camunda8WorkerSettings workerSettingsFor(
      String workflowModuleId,
      String bpmnProcessId,
      String taskDefinition);

}
