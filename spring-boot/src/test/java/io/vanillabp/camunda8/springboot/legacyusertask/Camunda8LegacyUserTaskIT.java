package io.vanillabp.camunda8.springboot.legacyusertask;

import static io.vanillabp.integration.adapter.migration.processservice.DeliveryRecords.OPEN_TASKS_WITHOUT_A_RECORD;
import static io.vanillabp.integration.adapter.migration.workflowtask.WorkflowTaskRegistry.MATCHING_NO_TASK;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.vanillabp.camunda8.deployment.Camunda8DeploymentService;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.camunda8.wiring.Camunda8TaskWiring;
import io.vanillabp.integration.adapter.migration.config.MigrationAdapterProperties;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.integration.test.utils.startup.StartupFindingsReader;
import io.vanillabp.integration.test.utils.startup.StartupFindingsReader.StartupFinding;

/**
 * What an application is told about a user task which an older Camunda Modeler drew. Such a
 * user task has no {@code zeebe:userTask}, so a job worker serves it. This adapter does not
 * take that shape.
 * <p>
 * Two situations are read against a real cluster. In the first, the shape is in the model the
 * application deploys now. In the second, the cluster holds the shape in an older version
 * only, and a workflow still stands at it. The application deploys a re-modelled version
 * next to it. The second situation is read twice: once for the tag without a job type, and
 * at the end once more for the tag with a {@code zeebe:taskDefinition} of its own. Both are
 * job-worker user tasks, so both get the same warning.
 * <p>
 * The test asserts what each boot says. It also writes every message it reads to
 * {@code target/legacy-user-task-messages.txt} and to the test report, because the output of
 * a test which passes is suppressed, and the wiki quotes those messages.
 * <p>
 * Two more things are measured here, because the messages rely on them. A user task without
 * {@code zeebe:userTask} gets a job of type {@code io.camunda.zeebe:userTask} even where the
 * model names a job type of its own. And a workflow standing at such a user task reaches
 * VanillaBP only in two steps: a process instance migration to a version with a Camunda user
 * task, which creates that user task without its {@code creating} listeners, and a process
 * instance modification which cancels the token in the user task and adds a new one. That
 * modification ends the migrated user task (state {@code CANCELED}) without its
 * {@code canceling} listeners, so VanillaBP does not hear of that end either.
 * <p>
 * A sentence which a test asks NOT to be in a message should be asserted positively in this
 * class as well, or be read from a constant of the main code. Otherwise a reworded message
 * leaves the negative assertion checking nothing. The sentence about a search for the formKey
 * is such a constant. So are the platform's sentence about a method which matches no task and
 * its finding about open tasks without a record. No boot of this class makes the platform
 * write those two, so they are read from the platform's constants.
 */
@ExtendWith(SuppressOutputExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestOnTheSharedCluster.ItsTestsAreOneScenario
public class Camunda8LegacyUserTaskIT extends TestOnTheSharedCluster {

  /**
   * How often a wait of this class asks again. It is the interval its own wait loop had.
   */
  private static final Duration ASK_EVERY = Duration.ofMillis(500);

  /**
   * The process under the id by which the CLUSTER knows it. This module runs with
   * {@code use-prefix}.
   */
  private static final String THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT = "test-app__LegacyUserTaskProcess";

  private static final Path THE_RECORD = Path.of("target", "legacy-user-task-messages.txt");

  private static final long THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN = 60_000;

  /** The workflow which stands at the job of the old shape. */
  private static long workflowOnTheOldShape;

  @Test
  @Order(1)
  @DisplayName("An earlier deployment left the old shape in the cluster, and a workflow stands at it")
  public void theClusterHoldsTheOldShape() throws Exception {

    Files.deleteIfExists(THE_RECORD);
    final var model = Files
        .readString(
            Path.of("src/test/resources/legacy-user-task/stephans-tag/legacy-user-task.bpmn"),
            StandardCharsets.UTF_8)
        .replace("\"LegacyUserTaskProcess\"", "\""
            + THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT
            + "\"");
    try (var client = testClient()) {
      final var deployed = client
          .newDeployResourceCommand()
          .addResourceStringUtf8(model, "legacy-user-task.bpmn")
          .send()
          .join();
      final var version = deployed.getProcesses().getFirst().getVersion();
      final var instance = client
          .newCreateInstanceCommand()
          .bpmnProcessId(THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT)
          .version(version)
          .variables(Map.of("id", "legacy-1"))
          .send()
          .join();
      workflowOnTheOldShape = instance.getProcessInstanceKey();
      record("the earlier deployment: version %d, workflow %d".formatted(version, instance.getProcessInstanceKey()));

      Await.until(
          () -> jobsOfTheOldShape(client) > 0,
          Duration.ofMillis(THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN), ASK_EVERY,
          "the job of the old shape to reach the search");

      // the same tag with a job type of its own, under a process id of its own: which job type
      // does the cluster create?
      final var withAJobType = Files
          .readString(
              Path.of("src/test/resources/legacy-user-task/stephans-tag-with-a-job-type/legacy-user-task.bpmn"),
              StandardCharsets.UTF_8)
          .replace("\"LegacyUserTaskProcess\"", "\"LegacyUserTaskWithAJobTypeProbe\"");
      client
          .newDeployResourceCommand()
          .addResourceStringUtf8(withAJobType, "legacy-user-task-with-a-job-type.bpmn")
          .send()
          .join();
      final var probe = client
          .newCreateInstanceCommand()
          .bpmnProcessId("LegacyUserTaskWithAJobTypeProbe")
          .latestVersion()
          .variables(Map.of("id", "probe-1"))
          .send()
          .join();
      final var probeDeadline = System.currentTimeMillis() + THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN;
      var probeJobs = java.util.List.<String>of();
      while (probeJobs.isEmpty() && (System.currentTimeMillis() < probeDeadline)) {
        Thread.sleep(500);
        probeJobs = client
            .newJobSearchRequest()
            .filter(filter -> filter.processInstanceKey(probe.getProcessInstanceKey()))
            .send()
            .join()
            .items()
            .stream()
            .map(job -> job.getType()
                + "/"
                + job.getKind()
                + "/"
                + job.getState())
            .toList();
      }
      record("a user task with zeebe:taskDefinition type 'manualMatching' gets the job(s): "
          + probeJobs);
      assertEquals(
          java.util.List.of(Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1
              + "/BPMN_ELEMENT/CREATED"),
          probeJobs,
          "the cluster ignores the job type of a user task and hands out its own user-task job");
      client.newCancelInstanceCommand(probe.getProcessInstanceKey()).send().join();
    }

  }

  @Test
  @Order(2)
  @DisplayName("(a) Stephan's tag as the version the application deploys now")
  public void theOldTagInTheModelOfThisBoot(
      final TestReporter reporter) throws IOException {

    final var failure = assertThrows(Throwable.class, () -> boot("stephans-tag").close());
    record(reporter, "(a) the tag of an older modeller, no job type", causes(failure));
    final var refused = causes(failure);
    assertTrue(
        refused.contains("does not deploy BPMN process 'LegacyUserTaskProcess' of workflow module 'test-app': "
            + "user task 'manualMatching' has no 'zeebe:userTask'."),
        () -> "process, module and element come first: "
            + refused);
    assertTrue(
        refused.contains("choose \"Camunda user task\" as its implementation (this writes '<zeebe:userTask />') "
            + "and set 'External form reference' to 'manualMatching', the task definition of the "
            + "@WorkflowTask method which serves it."),
        () -> "the fix in the words of the Modeler, with the task definition of the method: "
            + refused);
    assertTrue(
        refused.contains("Older versions of this process which the cluster already holds may keep this shape; "
            + "they are not refused."),
        () -> "the version the cluster holds is not the problem: "
            + refused);
    assertTrue(
        refused.contains("Open right now: 1 job(s) of type 'io.camunda.zeebe:userTask'"),
        () -> "the workflow which stands at the old version is counted: "
            + refused);
    assertFalse(
        refused.contains(Camunda8DeploymentService.A_SEARCH_FOR_THE_FORM_KEY_FINDS_THEM),
        () -> "the element carries no formKey, so nothing is said about a search for one: "
            + refused);

  }

  @Test
  @Order(3)
  @DisplayName("(a) What a current modeller writes, as the version the application deploys now")
  public void theModellerDefaultInTheModelOfThisBoot(
      final TestReporter reporter) throws IOException {

    final var failure = assertThrows(Throwable.class, () -> boot("modeller-default").close());
    record(reporter, "(a) <bpmn:userTask id=\"Activity_0vefbga\">", causes(failure));
    final var refused = causes(failure);
    assertTrue(
        refused.contains("user task 'Activity_0vefbga' has no 'zeebe:userTask'.") && refused
            .contains("set 'External form reference' to the task definition of the @WorkflowTask "
                + "method which serves it."),
        () -> "no method names the element id, so no task definition is guessed: "
            + refused);

  }

  @Test
  @Order(4)
  @DisplayName("(b) The old shape in an older version only, next to a re-modelled one")
  public void theOldTagInAnOlderVersion(
      final CapturedOutput output,
      final TestReporter reporter) throws Exception {

    final var before = output.getAll().length();
    final var application = assertDoesNotThrow(() -> boot("current"));
    final List<StartupFinding> findings;
    try {
      findings = StartupFindingsReader.findingsOf(application.getBean(MigrationAdapterProperties.class));
      // whatever the running application says about the standing workflow
      Thread.sleep(10_000);
    } finally {
      application.close();
    }
    final var said = output.getAll().substring(before);
    record(reporter, "(b) older version with the old tag, current version re-modelled", said);
    final var warning = theFindingAboutTheHeldVersion(findings,
        "Version 1 of this BPMN process, which the cluster still holds, has user task(s) "
            + "without 'zeebe:userTask': 'manualMatching'. A job worker serves such a user task, and "
            + "VanillaBP does not. 1 workflow(s) still run on version 1");
    assertTrue(
        warning.contains("Migrate those process instances in Camunda Operate to a newer version of this "
            + "process which already uses Camunda user tasks ('zeebe:userTask'), such as version"),
        () -> "and the way out: "
            + warning);
    assertTrue(
        warning.contains("cancel the token in the user task and add a new one at the same user task after "
            + "the migration, in Operate with \"Modify instance\""),
        () -> "and the second step, which the migration below proves to be needed: "
            + warning);
    assertTrue(
        warning.contains("without running its 'creating' listeners, so neither VanillaBP nor the Business "
            + "Cockpit hears of it."),
        () -> "the warning names everything which misses the migrated user task: "
            + warning);
    assertTrue(
        findings
            .stream()
            .anyMatch(finding -> isAboutTheProcess(finding) && finding.message()
                .contains("but a workflow on version 1 which reaches a user task without "
                    + "'zeebe:userTask' is not served at all")),
        () -> "the finding about older versions no longer says only that they keep being served: "
            + findings);
    assertTrue(
        findings
            .stream()
            .noneMatch(finding -> finding.message().contains(OPEN_TASKS_WITHOUT_A_RECORD)),
        () -> "the job of the old user task is never delivered here, so it is no task whose delivery "
            + "could run a method twice: "
            + findings);
    assertTrue(
        said.contains("wired 0 task(s) and 1 user task(s) of BPMN process 'LegacyUserTaskProcess'"),
        () -> "the wiring counts the user task: "
            + said);

  }

  @Test
  @Order(5)
  @DisplayName("(a) Stephan's tag with a job type, as the version the application deploys now")
  public void theOldTagWithAJobTypeInTheModelOfThisBoot(
      final TestReporter reporter) throws IOException {

    final var failure = assertThrows(Throwable.class, () -> boot("stephans-tag-with-a-job-type").close());
    record(reporter, "(a') the tag of an older modeller with a job type", causes(failure));
    final var refused = causes(failure);
    assertTrue(
        refused.contains("does not deploy BPMN process 'LegacyUserTaskProcess' of workflow module 'test-app': "
            + "user task 'manualMatching' has no 'zeebe:userTask'."),
        () -> "a job type of its own does not make it something else than a job-worker user task: "
            + refused);
    assertTrue(
        refused.contains("The job type in 'zeebe:taskDefinition' ('manualMatching' for 'manualMatching') does "
            + "not change that: the cluster ignores a job type on a user task and hands out a job of type "
            + "'io.camunda.zeebe:userTask'"),
        () -> "the message says why the job type does not help, as measured in the first step: "
            + refused);
    assertTrue(
        refused.contains("set 'External form reference' to 'manualMatching', the task definition of the "
            + "@WorkflowTask method which serves it."),
        () -> "the fix with the task definition of the method: "
            + refused);
    assertFalse(
        refused.contains(MATCHING_NO_TASK),
        () -> "and not that the method matches no task: "
            + refused);

  }

  @Test
  @Order(6)
  @DisplayName("Migrating the workflow to the re-modelled version, the way Operate does it")
  public void migratingTheWorkflowToTheRemodelledVersion(
      final TestReporter reporter) throws Exception {

    final var application = assertDoesNotThrow(() -> boot("current"));
    final var aggregate = new LegacyUserTaskAggregate();
    aggregate.setId("legacy-1");
    application.getBean(LegacyUserTaskAggregateRepository.class).save(aggregate);
    final var lines = new ArrayList<String>();
    try (var client = testClient()) {
      // the version this boot deployed: the newest one which carries the listeners VanillaBP
      // writes into a Camunda user task
      final var found = new AtomicReference<io.camunda.client.api.search.response.ProcessDefinition>();
      Await.until(
          () -> {
            for (final var definition : client
                .newProcessDefinitionSearchRequest()
                .filter(filter -> filter.processDefinitionId(THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT))
                .sort(sort -> sort.version().desc())
                .send()
                .join()
                .items()) {
              final var xml = client
                  .newProcessDefinitionGetXmlRequest(definition.getProcessDefinitionKey())
                  .send()
                  .join();
              if (xml.contains("zeebe:userTask") && xml.contains("io.vanillabp.userTask:")) {
                found.set(definition);
                return true;
              }
            }
            return false;
          },
          Duration.ofMillis(THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN),
          Duration.ofMillis(500),
          "the search to show a version deployed by the boot which carries a Camunda user task");
      final var target = found.get();
      lines.add("target: version %d, key %d".formatted(target.getVersion(), target.getProcessDefinitionKey()));
      final var deliveredBefore = LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS.size();
      try {
        client
            .newMigrateProcessInstanceCommand(workflowOnTheOldShape)
            .migrationPlan(target.getProcessDefinitionKey())
            .addMappingInstruction("manualMatching", "manualMatching")
            .send()
            .join();
        lines.add("migration accepted");
      } catch (final Exception e) {
        lines.add("migration refused: "
            + causes(e));
      }
      // a delivery takes well under a second once the job exists. Twenty seconds without one
      // is the answer
      final var deadline = System.currentTimeMillis() + 20_000;
      while ((LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS.size() == deliveredBefore) && (System
          .currentTimeMillis() < deadline)) {
        Thread.sleep(500);
      }
      lines.add("after migration, deliveries: "
          + LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS);
      lines.add(whatTheClusterShows(client));
      assertTrue(lines.contains("migration accepted"), () -> String.join("\n", lines));
      assertEquals(
          deliveredBefore,
          LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS.size(),
          () -> "the migration creates the Camunda user task without its creating listener: "
              + String.join("\n", lines));
      assertTrue(
          lines.get(lines.size() - 1).contains("/manualMatching/CREATED/"),
          () -> "the user task exists all the same: "
              + String.join("\n", lines));
      final var migratedUserTask = client
          .newUserTaskSearchRequest()
          .filter(filter -> filter.processInstanceKey(workflowOnTheOldShape).elementId("manualMatching"))
          .send()
          .join()
          .items()
          .getFirst()
          .getUserTaskKey();
      final var canceledBefore = LegacyUserTaskWorkflowService.CANCELED_TASK_IDS.size();
      {
        final var elementInstance = client
            .newElementInstanceSearchRequest()
            .filter(filter -> filter.processInstanceKey(workflowOnTheOldShape).elementId("manualMatching"))
            .send()
            .join()
            .items();
        lines.add("element instances: "
            + elementInstance.stream()
                .map(item -> item.getElementInstanceKey()
                    + "/"
                    + item.getState()
                    + "/"
                    + item.getProcessDefinitionKey())
                .toList());
        final var active = elementInstance
            .stream()
            .filter(item -> "ACTIVE".equals(String.valueOf(item.getState())))
            .findFirst()
            .orElseThrow();
        client
            .newModifyProcessInstanceCommand(workflowOnTheOldShape)
            .terminateElement(active.getElementInstanceKey())
            .and()
            .activateElement("manualMatching")
            .send()
            .join();
        lines.add("modification accepted");
        final var secondDeadline = System.currentTimeMillis() + THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN;
        while ((LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS.size() == deliveredBefore) && (System
            .currentTimeMillis() < secondDeadline)) {
          Thread.sleep(500);
        }
        lines.add("after modification, deliveries: "
            + LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS);
        lines.add(whatTheClusterShows(client));
        assertEquals(
            deliveredBefore + 1,
            LegacyUserTaskWorkflowService.DELIVERED_TASK_IDS.size(),
            () -> "the token added by the modification creates the user task with its listeners: "
                + String.join("\n", lines));
        // the delivery of the new user task above came after the old one was ended, so a
        // 'canceling' listener of the old one would have been answered by now
        final var theMigratedUserTaskEnded = stateOfTheUserTask(client, migratedUserTask, "CANCELED");
        lines.add("the migrated user task %d after the modification: %s, canceled deliveries: %s"
            .formatted(migratedUserTask, theMigratedUserTaskEnded, LegacyUserTaskWorkflowService.CANCELED_TASK_IDS));
        assertEquals(
            "CANCELED",
            theMigratedUserTaskEnded,
            () -> "the modification ends the migrated user task: "
                + String.join("\n", lines));
        assertEquals(
            canceledBefore,
            LegacyUserTaskWorkflowService.CANCELED_TASK_IDS.size(),
            () -> "the migrated user task ends without its canceling listener, so VanillaBP never hears "
                + "of its end either: "
                + String.join("\n", lines));
      }
    } finally {
      application.close();
    }
    record(reporter, "migration to the re-modelled version", String.join("\n", lines));

  }

  @Test
  @Order(7)
  @DisplayName("(b) The old shape with a job type in an older version only, next to a re-modelled one")
  public void theOldTagWithAJobTypeInAnOlderVersion(
      final CapturedOutput output,
      final TestReporter reporter) throws Exception {

    final int heldVersion;
    try (var client = testClient()) {
      final var model = Files
          .readString(
              Path.of("src/test/resources/legacy-user-task/stephans-tag-with-a-job-type/legacy-user-task.bpmn"),
              StandardCharsets.UTF_8)
          .replace("\"LegacyUserTaskProcess\"", "\""
              + THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT
              + "\"");
      // deployed past the adapter, as an earlier release of the application did. The adapter
      // refuses this shape in the model it deploys itself, see the step before
      final var deployed = client
          .newDeployResourceCommand()
          .addResourceStringUtf8(model, "legacy-user-task.bpmn")
          .send()
          .join();
      heldVersion = deployed.getProcesses().getFirst().getVersion();
      final var instance = client
          .newCreateInstanceCommand()
          .bpmnProcessId(THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT)
          .version(heldVersion)
          .variables(Map.of("id", "legacy-2"))
          .send()
          .join();
      record("the earlier deployment with a job type: version %d, workflow %d"
          .formatted(heldVersion, instance.getProcessInstanceKey()));
      // the warning counts the ACTIVE process instances of the held version through the
      // search, so the workflow has to be in that index before the application starts. The
      // job index is a different one, and it can be ahead of the index of process instances.
      // The process definitions have an index of their own as well. A version which is not in
      // it yet is no held version for the application, so nothing is counted for it
      final var definitionKey = deployed.getProcesses().getFirst().getProcessDefinitionKey();
      Await.until(
          () -> !client
              .newProcessInstanceSearchRequest()
              .filter(filter -> filter
                  .processInstanceKey(instance.getProcessInstanceKey())
                  .processDefinitionKey(definitionKey)
                  .state(ProcessInstanceState.ACTIVE))
              .send()
              .join()
              .items()
              .isEmpty() && !client
                  .newJobSearchRequest()
                  .filter(filter -> filter.processInstanceKey(instance.getProcessInstanceKey()))
                  .send()
                  .join()
                  .items()
                  .isEmpty() && !client
                      .newProcessDefinitionSearchRequest()
                      .filter(filter -> filter.processDefinitionKey(definitionKey))
                      .send()
                      .join()
                      .items()
                      .isEmpty(),
          Duration.ofMillis(THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN), ASK_EVERY,
          "the old shape with a job type, the workflow on it, and its job, to reach the search");
    }

    final var before = output.getAll().length();
    final var application = assertDoesNotThrow(() -> boot("current"));
    final List<StartupFinding> findings;
    try {
      findings = StartupFindingsReader.findingsOf(application.getBean(MigrationAdapterProperties.class));
    } finally {
      application.close();
    }
    final var said = output.getAll().substring(before);
    record(reporter, "(b') older version with the old tag and a job type, current version re-modelled", said);
    final var warning = theFindingAboutTheHeldVersion(findings,
        "Version %d of this BPMN process, which the cluster still holds, has user task(s) "
            .formatted(heldVersion)
            + "without 'zeebe:userTask': 'manualMatching'. A job worker serves such a user task, and "
            + "VanillaBP does not. 1 workflow(s) still run on version %d".formatted(heldVersion));
    assertTrue(
        warning.contains("Migrate those process instances in Camunda Operate to a newer version of this "
            + "process which already uses Camunda user tasks ('zeebe:userTask'), such as version"),
        () -> "and the way out: "
            + warning);
    assertTrue(
        warning.contains("cancel the token in the user task and add a new one at the same user task after "
            + "the migration, in Operate with \"Modify instance\""),
        () -> "and the second step: "
            + warning);

  }

  /**
   * Whether a startup finding is about the BPMN process of this test.
   */
  private static boolean isAboutTheProcess(
      final StartupFinding finding) {

    return (finding.scope() != null) && finding.scope().contains("LegacyUserTaskProcess");

  }

  /**
   * The message of the ONE finding about this test's process which starts with the given
   * words. Every later assertion reads this message. So a sentence from another finding
   * cannot stand in for a sentence of this one. The test fails here if there is no such
   * finding.
   */
  private static String theFindingAboutTheHeldVersion(
      final List<StartupFinding> findings,
      final String firstWords) {

    return findings
        .stream()
        .filter(finding -> isAboutTheProcess(finding) && finding.message().contains(firstWords))
        .map(StartupFinding::message)
        .findFirst()
        .orElseThrow(() -> new AssertionError(
            "the version and its user task are named in one finding of the start: "
                + findings));

  }

  private static String whatTheClusterShows(
      final CamundaClient client) throws InterruptedException {

    Thread.sleep(3_000);
    final var userTasks = client
        .newUserTaskSearchRequest()
        .filter(filter -> filter.processInstanceKey(workflowOnTheOldShape))
        .send()
        .join()
        .items()
        .stream()
        .map(task -> task.getUserTaskKey()
            + "/"
            + task.getElementId()
            + "/"
            + task.getState()
            + "/def "
            + task.getProcessDefinitionKey())
        .toList();
    final var jobs = client
        .newJobSearchRequest()
        .filter(filter -> filter.processInstanceKey(workflowOnTheOldShape))
        .send()
        .join()
        .items()
        .stream()
        .map(job -> job.getJobKey()
            + "/"
            + job.getType()
            + "/"
            + job.getState()
            + "/"
            + job.getKind()
            + "/def "
            + job.getProcessDefinitionKey())
        .toList();
    return "user tasks: %s\njobs: %s".formatted(userTasks, jobs);

  }

  /**
   * Reads the state of one user task from the search until it shows the expected one or
   * the export pipeline had time enough to catch up.
   *
   * @return the last state the search showed
   */
  private static String stateOfTheUserTask(
      final CamundaClient client,
      final long userTaskKey,
      final String expected) throws InterruptedException {

    final var deadline = System.currentTimeMillis() + THE_EXPORT_PIPELINE_CATCHES_UP_WITHIN;
    var state = "";
    while (!expected.equals(state) && (System.currentTimeMillis() < deadline)) {
      state = client
          .newUserTaskSearchRequest()
          .filter(filter -> filter.userTaskKey(userTaskKey))
          .send()
          .join()
          .items()
          .stream()
          .map(task -> String.valueOf(task.getState()))
          .findFirst()
          .orElse("");
      if (!expected.equals(state)) {
        Thread.sleep(500);
      }
    }
    return state;

  }

  private static long jobsOfTheOldShape(
      final CamundaClient client) {

    return client
        .newJobSearchRequest()
        .filter(filter -> filter
            .processDefinitionId(THE_PROCESS_AS_THE_CLUSTER_KNOWS_IT)
            .type(Camunda8TaskWiring.TASKDEFINITION_USERTASK_WORKER_V1))
        .send()
        .join()
        .items()
        .size();

  }

  private static String causes(
      final Throwable failure) {

    final var messages = new ArrayList<String>();
    for (var cause = failure; cause != null; cause = cause.getCause()) {
      messages
          .add(cause.getClass().getName()
              + ": "
              + cause.getMessage());
    }
    return String.join("\n  caused by ", messages);

  }

  private static void record(
      final String text) throws IOException {

    Files.createDirectories(THE_RECORD.getParent());
    Files
        .writeString(THE_RECORD, text
            + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

  }

  private static void record(
      final TestReporter reporter,
      final String situation,
      final String whatWasSaid) throws IOException {

    reporter.publishEntry(situation, whatWasSaid);
    record("===== "
        + situation
        + "\n"
        + whatWasSaid
        + "\n");

  }

  private static CamundaClient testClient() {

    return CamundaClient
        .newClientBuilder()
        .preferRestOverGrpc(true)
        .restAddress(URI.create(restAddress()))
        .grpcAddress(URI.create(grpcAddress()))
        .build();

  }

  private static ConfigurableApplicationContext boot(
      final String modelDirectory) {

    final var boot = new ArrayList<String>();
    boot.add("--spring.config.name=camunda8-legacy-user-task-it");
    boot
        .add("--vanillabp.adapters.c8.rest-address="
            + restAddress());
    boot
        .add("--vanillabp.adapters.c8.grpc-address="
            + grpcAddress());
    boot
        .add("--vanillabp.workflow-modules.test-app.adapters.c8.resources-location=classpath*:legacy-user-task/%s"
            .formatted(modelDirectory));
    return new SpringApplicationBuilder(LegacyUserTaskTestApplication.class).run(boot.toArray(String[]::new));

  }

}
