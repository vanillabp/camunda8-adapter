package io.vanillabp.camunda8.springboot.servedelsewhere;

import static io.vanillabp.integration.adapter.migration.workflowtask.DeployedProcessVersionsCheck.SERVED_BY_NO_METHOD;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.camunda.client.api.worker.JobWorker;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.integration.adapter.migration.config.MigrationAdapterProperties;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.integration.test.utils.startup.StartupFindingsReader;
import io.vanillabp.integration.test.utils.startup.StartupFindingsReader.StartupFinding;

/**
 * Message events which this application does not serve, against a real cluster: a start without
 * a method and without a word about it, a start which says that another worker serves them, and
 * a version the cluster still holds with an event nobody serves.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8MessageEventsServedElsewhereIT extends TestOnTheSharedCluster {

  private static final String TASKS = "vanillabp.workflow-modules.test-app.workflows.ServedElsewhereProcess.tasks.";

  private static final String THE_THROW_EVENT_IS_SERVED_ELSEWHERE = TASKS
      + "Event_AskSupplier.implemented-externally=true";

  private static final String THE_END_EVENT_IS_SERVED_ELSEWHERE = TASKS
      + "Event_ConfirmOrder.implemented-externally=true";

  /**
   * The process as the cluster knows it, because the application runs with {@code use-prefix}.
   */
  private static final String THE_PROCESS_AT_THE_CLUSTER = "test-app__ServedElsewhereProcess";

  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(120);

  @Test
  @DisplayName("Events nobody serves end the start, and the messages hold the lines to copy")
  public void eventsNobodyServesEndTheStart(
      final CapturedOutput output) {

    final var before = output.getAll().length();
    final var failure = assertThrows(RuntimeException.class, () -> boot().close());

    final var refusal = rootMessage(failure);
    assertTrue(refusal.contains("Event_AskSupplier"), refusal);
    assertTrue(refusal.contains("Event_ConfirmOrder"), refusal);
    assertTrue(refusal.contains(THE_THROW_EVENT_IS_SERVED_ELSEWHERE), refusal);
    assertTrue(refusal.contains(THE_END_EVENT_IS_SERVED_ELSEWHERE), refusal);
    assertFalse(refusal.contains("Event_NotifyCustomer: add"), refusal);

    final var logged = output.getAll().substring(before);
    assertTrue(
        logged.contains("VanillaBP 2.0 did not read these events"),
        () -> "the adapter says why a model which started before does not start now: "
            + logged);

  }

  @Test
  @DisplayName("Events marked as served elsewhere are left to the other worker, and the workflow ends")
  public void eventsServedElsewhereAreLeftToTheOtherWorker() {

    try (var application = boot(THE_THROW_EVENT_IS_SERVED_ELSEWHERE,
        THE_END_EVENT_IS_SERVED_ELSEWHERE); var client = clientOfAnotherApplication(); var askSupplier = completing(
            client, "askSupplier"); var confirmOrder = completing(client, "confirmOrder")) {

      final var transactions = application.getBean(TransactionTemplate.class);
      final var workflowService = application.getBean(ServedElsewhereWorkflowService.class);
      final var repository = application.getBean(ServedElsewhereAggregateRepository.class);
      final var aggregateId = transactions
          .execute(status -> workflowService.startWorkflow().getId());

      Await.until(
          () -> repository.findById(aggregateId).orElseThrow().isTheWorkflowEnded(),
          WAIT_AT_MOST, ASK_EVERY,
          "the workflow to pass the event served here and the two events served elsewhere");
      assertTrue(
          repository.findById(aggregateId).orElseThrow().isTheCustomerWasNotified(),
          "the event with a method is served by this application");

    }

  }

  @Test
  @DisplayName("An event of a version the cluster still holds is reported where no method serves it")
  public void anEventOfAHeldVersionIsReported() {

    try (var client = clientOfAnotherApplication()) {
      final var olderVersion = deployAVersionEndingWithTheEvent(client, "droppedLater");
      final var workflow = startAWorkflowOn(client, olderVersion, "1");
      awaitTheSearchToKnow(client, olderVersion, workflow);
    }

    try (var application = boot(THE_THROW_EVENT_IS_SERVED_ELSEWHERE, THE_END_EVENT_IS_SERVED_ELSEWHERE)) {
      final var findings = StartupFindingsReader
          .findingsOf(application.getBean(MigrationAdapterProperties.class));
      assertTrue(
          findings
              .stream()
              .map(StartupFinding::message)
              .anyMatch(message -> message.contains(SERVED_BY_NO_METHOD) && message.contains("'droppedLater'")),
          () -> "the start names the event of the older version: "
              + findings);
    }

  }

  @Test
  @DisplayName("An event of another version is served by the worker which knows its task definition")
  public void anEventOfAnotherVersionIsServedByTheSameWorker() {

    try (var application = boot(THE_THROW_EVENT_IS_SERVED_ELSEWHERE,
        THE_END_EVENT_IS_SERVED_ELSEWHERE); var client = clientOfAnotherApplication()) {

      final var repository = application.getBean(ServedElsewhereAggregateRepository.class);
      final var aggregateId = repository.save(new ServedElsewhereAggregate()).getId();

      // the application never read this version. Its worker gets the job because of the job type
      final var anotherVersion = deployAVersionEndingWithTheEvent(client, "notifyCustomer");
      startAWorkflowOn(client, anotherVersion, String.valueOf(aggregateId));

      Await.until(
          () -> repository.findById(aggregateId).orElseThrow().isTheCustomerWasNotified(),
          WAIT_AT_MOST, ASK_EVERY,
          "the method to serve the event of the other version");

    }

  }

  /**
   * Deploys the process with a model which holds nothing but a message end event.
   *
   * @return The key of that version
   */
  private static long deployAVersionEndingWithTheEvent(
      final CamundaClient client,
      final String taskDefinition) {

    return client
        .newDeployResourceCommand()
        .addResourceStringUtf8(
            """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="Definitions_other_version" targetNamespace="http://bpmn.io/schema/bpmn">
                  <bpmn:process id="%1$s" isExecutable="true">
                    <bpmn:startEvent id="Start"><bpmn:outgoing>f1</bpmn:outgoing></bpmn:startEvent>
                    <bpmn:sequenceFlow id="f1" sourceRef="Start" targetRef="Event_OfAnotherVersion" />
                    <bpmn:endEvent id="Event_OfAnotherVersion">
                      <bpmn:extensionElements>
                        <zeebe:taskDefinition type="%1$s__%2$s" />
                      </bpmn:extensionElements>
                      <bpmn:incoming>f1</bpmn:incoming>
                      <bpmn:messageEventDefinition id="Event_OfAnotherVersion_Definition" />
                    </bpmn:endEvent>
                  </bpmn:process>
                </bpmn:definitions>
                """
                .formatted(THE_PROCESS_AT_THE_CLUSTER, taskDefinition),
            "served-elsewhere.bpmn")
        .send()
        .join()
        .getProcesses()
        .getFirst()
        .getProcessDefinitionKey();

  }

  private static long startAWorkflowOn(
      final CamundaClient client,
      final long version,
      final String aggregateId) {

    return client
        .newCreateInstanceCommand()
        .processDefinitionKey(version)
        .variables(Map.of("id", aggregateId))
        .send()
        .join()
        .getProcessInstanceKey();

  }

  /**
   * The start asks the search which versions the cluster holds and which of them still have
   * workflows. An exporter feeds the search, so it learns about both a moment later. Process
   * definitions and workflows have an index of their own each, and either one can be ahead. A
   * version which the search does not know yet is no held version for the application.
   */
  private static void awaitTheSearchToKnow(
      final CamundaClient client,
      final long version,
      final long workflow) {

    Await.until(
        () -> !client
            .newProcessInstanceSearchRequest()
            .filter(filter -> filter
                .processInstanceKey(workflow)
                .processDefinitionKey(version)
                .state(ProcessInstanceState.ACTIVE))
            .send()
            .join()
            .items()
            .isEmpty() && !client
                .newProcessDefinitionSearchRequest()
                .filter(filter -> filter.processDefinitionKey(version))
                .send()
                .join()
                .items()
                .isEmpty(),
        WAIT_AT_MOST, ASK_EVERY,
        "the search to know the older version and the workflow on it");

  }

  private static JobWorker completing(
      final CamundaClient client,
      final String taskDefinition) {

    return client
        .newWorker()
        .jobType("%s__%s".formatted(THE_PROCESS_AT_THE_CLUSTER, taskDefinition))
        .handler((
            jobClient,
            job) -> jobClient.newCompleteCommand(job).send().join())
        .open();

  }

  private static String rootMessage(
      final Throwable throwable) {

    var cause = throwable;
    while ((cause.getCause() != null) && (cause.getCause() != cause)) {
      cause = cause.getCause();
    }
    return String.valueOf(cause.getMessage());

  }

  private static CamundaClient clientOfAnotherApplication() {

    return CamundaClient
        .newClientBuilder()
        .preferRestOverGrpc(true)
        .restAddress(URI.create(restAddress()))
        .grpcAddress(URI.create(grpcAddress()))
        .build();

  }

  private static ConfigurableApplicationContext boot(
      final String... properties) {

    final var arguments = new ArrayList<>(
        List.of(
            "spring.config.name=camunda8-message-events-it",
            "vanillabp.adapters.c8.rest-address="
                + restAddress(),
            "vanillabp.adapters.c8.grpc-address="
                + grpcAddress(),
            "vanillabp.workflow-modules.test-app.adapters.c8.resources-location="
                + "classpath*:message-events-served-elsewhere"));
    arguments.addAll(List.of(properties));
    return new SpringApplicationBuilder(ServedElsewhereTestApplication.class)
        .run(arguments.stream().map("--%s"::formatted).toArray(String[]::new));

  }

}
