package io.vanillabp.camunda8.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.zeebe.model.bpmn.Bpmn;
import io.vanillabp.camunda8.Camunda8ProcessingContext;
import io.vanillabp.camunda8.TestCollaborators;
import io.vanillabp.camunda8.TestScoping;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8ClientFactory;
import io.vanillabp.camunda8.wiring.Camunda8JobTimeoutResolver;
import io.vanillabp.camunda8.wiring.Camunda8TaskWiring;
import io.vanillabp.integration.adapter.spi.NameClashAvoidance;
import io.vanillabp.integration.adapter.spi.workflowtask.BpmnTaskSpec;
import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * For which tasks of a model this adapter opens a worker, where the configuration says
 * {@code implemented-externally}. The cluster hands a job to whoever asks first. So a worker
 * for a task which something else serves would take its jobs away and fail them.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8TaskServedElsewhereGetsNoWorkerTest {

  private static final String MODULE = "loan-approval";

  private static final String PROCESS = "LoanApproval";

  private static final String FILE = "loan-approval.bpmn";

  private static final String A_SERVICE_TASK_AND_A_MESSAGE_EVENT = """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
        <bpmn:process id="LoanApproval" isExecutable="true">
          <bpmn:serviceTask id="Activity_Check">
            <bpmn:extensionElements><zeebe:taskDefinition type="check" /></bpmn:extensionElements>
          </bpmn:serviceTask>
          <bpmn:endEvent id="Event_Confirm">
            <bpmn:extensionElements><zeebe:taskDefinition type="confirm" /></bpmn:extensionElements>
            <bpmn:messageEventDefinition id="Confirm_Definition" />
          </bpmn:endEvent>
        </bpmn:process>
      </bpmn:definitions>
      """;

  /**
   * An application with methods for some names and a line for some elements.
   */
  static class Application extends Camunda8DeploymentServiceTest.NoOpInvoker {

    private final Set<String> namesWithAMethod;

    private final Set<String> markedElements;

    Application(
        final Set<String> namesWithAMethod,
        final Set<String> markedElements) {

      this.namesWithAMethod = namesWithAMethod;
      this.markedElements = markedElements;

    }

    @Override
    public boolean workflowTaskHandlerExists(
        final String workflowModuleId,
        final String bpmnProcessId,
        final String taskDefinitionOrActivityId) {

      return namesWithAMethod.contains(taskDefinitionOrActivityId);

    }

    @Override
    public boolean isImplementedExternally(
        final String adapterId,
        final String workflowModuleId,
        final String bpmnProcessId,
        final BpmnTaskSpec task) {

      return markedElements.contains(task.activityId());

    }

  }

  @Test
  @DisplayName("A marked service task and a marked message event get no worker")
  public void aMarkedTaskGetsNoWorker() {

    assertEquals(
        List.of("Activity_Check"),
        elementsWithAWorker(new Application(Set.of("check"), Set.of("Event_Confirm"))));
    assertEquals(
        List.of("Event_Confirm"),
        elementsWithAWorker(new Application(Set.of("confirm"), Set.of("Activity_Check"))));

  }

  @Test
  @DisplayName("A line for the whole workflow takes no worker away from a task with a method")
  public void aLineAboveTheTaskLeavesAServedTaskItsWorker() {

    assertEquals(
        List.of("Activity_Check"),
        elementsWithAWorker(new Application(Set.of("check"), Set.of("Activity_Check", "Event_Confirm"))));
    assertEquals(
        List.of("Event_Confirm"),
        elementsWithAWorker(new Application(Set.of("Event_Confirm"), Set.of("Activity_Check", "Event_Confirm"))),
        "and a method may name the task by its element id");

  }

  @Test
  @DisplayName("The count of open jobs covers a task with a method, also below a line for the whole workflow")
  public void theOpenJobsOfAServedTaskAreCounted() {

    final var held = A_SERVICE_TASK_AND_A_MESSAGE_EVENT
        .replace("id=\"LoanApproval\"", "id=\"loan-approval__LoanApproval\"")
        .replace("type=\"", "type=\"loan-approval__LoanApproval__");

    assertEquals(
        Set.of("loan-approval__LoanApproval__check"),
        AClusterHolding
            .theseModels(
                Map.of(1, held),
                new Application(Set.of("check"), Set.of("Activity_Check", "Event_Confirm")))
            .jobTypesTheAdapterDeliversFor(MODULE, PROCESS),
        "the task with a method gets a worker, so its open jobs belong to the count");

  }

  private static final String TWO_ELEMENTS_WITH_ONE_JOB_TYPE = """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
        <bpmn:process id="LoanApproval" isExecutable="true">
          <bpmn:serviceTask id="Activity_Check">
            <bpmn:extensionElements><zeebe:taskDefinition type="shared" /></bpmn:extensionElements>
          </bpmn:serviceTask>
          <bpmn:endEvent id="Event_Confirm">
            <bpmn:extensionElements><zeebe:taskDefinition type="shared" /></bpmn:extensionElements>
            <bpmn:messageEventDefinition id="Confirm_Definition" />
          </bpmn:endEvent>
        </bpmn:process>
      </bpmn:definitions>
      """;

  @Test
  @DisplayName("A worker which takes the jobs of a marked task is a warning naming both elements and the job type")
  public void aSharedJobTypeIsAWarning(
      final CapturedOutput output) {

    final var logged = start(
        output, new Application(Set.of("Activity_Check"), Set.of("Event_Confirm")), TWO_ELEMENTS_WITH_ONE_JOB_TYPE);

    assertTrue(
        logged.contains(
            "'Event_Confirm' of BPMN process 'LoanApproval' shares job type 'loan-approval__LoanApproval__shared' "
                + "with 'Activity_Check' of BPMN process 'LoanApproval'"),
        () -> "the worker of the served task asks for the job type of both: "
            + logged);

  }

  @Test
  @DisplayName("A marked task with a job type of its own is no warning")
  public void aJobTypeOfItsOwnIsNoWarning(
      final CapturedOutput output) {

    final var logged = start(
        output, new Application(Set.of("Activity_Check"), Set.of("Event_Confirm")), A_SERVICE_TASK_AND_A_MESSAGE_EVENT);

    assertTrue(logged.contains("opened job worker"), logged);
    assertFalse(logged.contains("shares job type"), logged);

  }

  private static String start(
      final CapturedOutput output,
      final Application application,
      final String xml) {

    final var before = output.getAll().length();
    final var service = adapterOf(application);
    final var context = wire(service, xml);
    try {
      service.startWorkflowProcessing(MODULE, context);
      return output.getAll().substring(before);
    } finally {
      service.stopWorkflowProcessing(MODULE, context);
    }

  }

  private static List<String> elementsWithAWorker(
      final Application application) {

    return wire(adapterOf(application), A_SERVICE_TASK_AND_A_MESSAGE_EVENT)
        .getTasksToWire()
        .stream()
        .map(Camunda8TaskWiring.Camunda8TaskToWire::activityId)
        .toList();

  }

  static Camunda8DeploymentService adapterOf(
      final Application application) {

    final var configuration = new Camunda8AdapterConfiguration();
    // nothing listens on this address, a worker is opened without contacting anybody
    configuration.setRestAddress("http://localhost:65535");
    configuration.setShutdownGrace(Duration.ofMillis(200));
    final var scoping = TestScoping.of(NameClashAvoidance.USE_PREFIX);
    return DeploymentServiceUnderTest.of(
        "c8", new Camunda8ClientFactory("c8", configuration), TestCollaborators.of(application, scoping),
        (
            workflowModuleId,
            bpmnProcessId,
            taskDefinition) -> Camunda8JobTimeoutResolver.DEFAULT_JOB_TIMEOUT,
        Duration.ofHours(1),
        adapterId -> configuration, scoping);

  }

  static Camunda8ProcessingContext wire(
      final Camunda8DeploymentService service,
      final String xml) {

    final var model = Bpmn
        .readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    final var context = service.prepareBpmn(MODULE, null, FILE, PROCESS, model);
    service.wireBpmn(MODULE, FILE, PROCESS, model, context);
    return context;

  }

}
