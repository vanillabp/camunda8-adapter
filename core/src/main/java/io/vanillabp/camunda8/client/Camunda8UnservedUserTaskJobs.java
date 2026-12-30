package io.vanillabp.camunda8.client;

import java.util.List;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.search.enums.JobState;
import io.vanillabp.camunda8.wiring.Camunda8TaskWiring;

/**
 * How many plain BPMN user tasks of one BPMN process are still waiting for somebody, as far
 * as the index of the cluster knows.
 *
 * <h2>Why the search subtracts instead of naming the open states</h2>
 *
 * The cluster serves a plain BPMN user task with a job of
 * {@link Camunda8TaskWiring#TASKDEFINITION_USERTASK_WORKER_V1}. So the question is how many
 * jobs of that type the process still has out. A search by process and job type alone
 * answers every job of that type the process ever had, because the index keeps a job after
 * it is over. Measured on 2026-09-28 against <code>camunda/camunda:8.9.21</code> by
 * {@code Camunda8ProbeOfAnOpenUserTaskIT}: a search on the key of a completed job still
 * answered with that job, as <code>TIMED_OUT</code> at once and as <code>COMPLETED</code>
 * five seconds later. A count read that way never goes down to zero. But that is the one
 * thing an upgrading application wants to watch.
 * <p>
 * So the state belongs in the search. It goes in as what a job which is over looks like,
 * not as a list of the states an open job may be in. Two searches are sent, and the second
 * is subtracted from the first. The first finds all jobs of that type. The second finds
 * those which the index holds in a state a job does not leave again. The reason is the
 * client, which adds values to its enums inside a release line. Line 8.10 brought
 * <code>PRIORITY_UPDATED</code> and <code>TIMEOUT_UPDATED</code>, and both are states of a
 * job which is still there. 8.10.0-rc1 named a job <code>TIMEOUT_UPDATED</code> five seconds
 * after its activation, where 8.9.21 named the same job <code>CREATED</code>. A list of open
 * states written here would have dropped such a job without a word. The subtraction counts
 * a state which nobody here knows as open. Then it says one task too many, and does not
 * hide one which somebody still has to finish. It is the same rule as everywhere else in
 * this adapter: a value which this build has no literal for lands on the harmless side,
 * see {@code Camunda8UnknownClientEnumsTest}.
 * <p>
 * The three lines agree about the plain case. Measured on 2026-10-01 by
 * {@code Camunda8CountOfOpenUnservedUserTasksIT} against <code>camunda/camunda:8.8.40</code>,
 * <code>8.9.21</code> and <code>8.10.0-rc3</code>, with one job of that type open and one
 * completed in the same process. Every line named the open job <code>CREATED</code> and the
 * completed one <code>COMPLETED</code>, and the count settled on one within 1.2 seconds. They
 * do not agree about the open job later in its life. That is the whole reason why the
 * search names the end states.
 *
 * <h2>Why the count comes from the job and not from the element instance</h2>
 *
 * An element instance search looks like the shorter way, and it is not. Checked against the
 * clients of <code>8.8.40</code>, <code>8.9.21</code> and <code>8.10.0</code>: first, such a
 * search has to filter on the element ids of the plain user tasks. An active element instance
 * of type <code>USER_TASK</code> also matches every Camunda user task of the process. The
 * filter on element id takes a set of values only from the 8.10 client on. On 8.8 and 8.9 it
 * takes one id, so the count would be one search per element instead of two per process.
 * Second, the state filter of an element instance search is as limited as the one of a job
 * search. It cannot exclude more than one value. So the subtraction above cannot be written
 * there, and only a filter on the active state is left. That is a list of the open states
 * again, the thing the job search avoids. Third, the type of an element instance does not
 * tell the two kinds apart. A plain BPMN user task and a Camunda user task are both a
 * <code>bpmn:userTask</code>. The job type does tell them apart. Only an id filter which takes
 * a set on 8.8 and 8.9 as well would reopen the question. <code>bin/client-api-changes.sh</code>
 * reports such a new method when a client pin moves.
 *
 * <h2>What the number is not</h2>
 *
 * An exporter feeds the index, so the index runs behind the engine at both ends. A task
 * which finished a moment ago can still be counted. One which opened a moment ago can be
 * missing completely. The same measurement answered "no job of that key" for a job which
 * was activated and open. The two searches are two readings as well. A job which finishes
 * between them is in the first and in the second. So this is a number to watch, not one to
 * rely on. Wherever the number is written, {@link #howManyAreOpen(Count)} gives the
 * sentence which says that.
 * <p>
 * It is public because the deployment writes the sentence, and an integration test reads
 * the numbers against a real cluster. It is not on the list of what an extension of the
 * pipeline is told. So it stays the adapter's own, and it may move with the next change.
 */
public final class Camunda8UnservedUserTaskJobs {

  private Camunda8UnservedUserTaskJobs() {
  }

  /**
   * The states a job does not leave again. Everything else counts as open, including a
   * literal which this build has never seen.
   */
  static final List<JobState> A_JOB_WHICH_IS_OVER = List.of(
      JobState.COMPLETED,
      JobState.CANCELED,
      JobState.ERROR_THROWN);

  /**
   * What the index answered about the jobs of the plain user task's type for one process.
   *
   * @param theIndexHolds How many jobs of that type it holds for the process, in whatever state
   * @param theIndexHasSeenFinish How many of those it holds in a state a job does not leave
   *          again
   */
  public record Count(
                      long theIndexHolds,
                      long theIndexHasSeenFinish) {

    /**
     * The number the deployment writes. It falls as those tasks are worked off.
     *
     * @return How many of them are still waiting for somebody. Never below zero. The two
     *         numbers are two readings, and a job which arrived between them is in the second
     *         one only
     */
    public long areOpen() {

      return Math.max(0L, theIndexHolds - theIndexHasSeenFinish);

    }

  }

  /**
   * Asks the index about the jobs of the plain user task's type for one process.
   *
   * @param client The client of the adapter asking
   * @param scopedBpmnProcessId The process definition id as the cluster knows it
   * @return Both numbers. Whatever the search threw is thrown on. The caller decides what a
   *         cluster which cannot answer costs
   */
  public static Count countFor(
      final CamundaClient client,
      final String scopedBpmnProcessId) {

    return countFor(client, scopedBpmnProcessId, null);

  }

  /**
   * Asks the index about the jobs of the plain user task's type for one version of a process.
   *
   * @param client The client of the adapter asking
   * @param scopedBpmnProcessId The process definition id as the cluster knows it
   * @param processDefinitionKey The key of the version to ask about, or <code>null</code> for
   *          every version
   * @return Both numbers. Whatever the search threw is thrown on. The caller decides what a
   *         cluster which cannot answer costs
   */
  public static Count countFor(
      final CamundaClient client,
      final String scopedBpmnProcessId,
      final Long processDefinitionKey) {

    // two readings and not one. Whoever reads them knows it, because Count never answers
    // less than zero
    final var allOfThatType = howManyJobs(client, scopedBpmnProcessId, processDefinitionKey, null);
    final var thoseWhichAreOver = howManyJobs(
        client, scopedBpmnProcessId, processDefinitionKey, A_JOB_WHICH_IS_OVER);
    return new Count(allOfThatType, thoseWhichAreOver);

  }

  /**
   * @param client The client of the adapter asking
   * @param scopedBpmnProcessId The process definition id as the cluster knows it
   * @param processDefinitionKey The version to ask about, or <code>null</code> for every
   *          version
   * @param states The states to count, or <code>null</code> to count the jobs of that type
   *          whatever state they are in
   * @return How many jobs the index holds for that question
   */
  private static long howManyJobs(
      final CamundaClient client,
      final String scopedBpmnProcessId,
      final Long processDefinitionKey,
      final List<JobState> states) {

    final var found = Camunda8Trail.call(client
        .newJobSearchRequest()
        .filter(filter -> {
          filter
              .processDefinitionId(scopedBpmnProcessId)
              .type(Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1);
          if (processDefinitionKey != null) {
            filter.processDefinitionKey(processDefinitionKey);
          }
          if (states != null) {
            filter.state(state -> state.in(states));
          }
        })
        // the TOTAL and not the page which came back. Only one item is fetched, because
        // only the number is wanted
        .page(page -> page.limit(1)), "SearchJobs of process '{}' and type '{}'", scopedBpmnProcessId,
        Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1);
    final var total = found.page().totalItems();
    return total == null
        ? 0L
        : total.longValue();

  }

  /**
   * What every message about such an element says about the number. So the refusal of the
   * deployment and the warning about a version the cluster holds say the same thing about it.
   * The sentence is short on purpose. It names the job type, so a reader can look the jobs up,
   * and it says once that the index runs behind the engine.
   *
   * @param count What the index answered, or <code>null</code> where the cluster did not answer
   *          at all
   * @return The sentence for the message, ending with a full stop
   */
  public static String howManyAreOpen(
      final Count count) {

    if (count == null) {
      return "The cluster did not answer how many jobs of type '%s' are open right now."
          .formatted(Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1);
    }
    return "Open right now: %d job(s) of type '%s', as far as the search index of the cluster knows (it runs a little behind the engine)."
        .formatted(Long.valueOf(count.areOpen()), Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1);

  }

}
