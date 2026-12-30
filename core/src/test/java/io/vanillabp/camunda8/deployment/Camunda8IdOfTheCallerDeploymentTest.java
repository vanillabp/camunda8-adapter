package io.vanillabp.camunda8.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.zeebe.model.bpmn.instance.CallActivity;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeIoMapping;
import io.vanillabp.camunda8.Camunda8ProcessingContext;
import io.vanillabp.camunda8.TestCollaborators;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8ClientFactory;
import io.vanillabp.camunda8.wiring.Camunda8JobTimeoutResolver;
import io.vanillabp.integration.adapter.spi.workflowend.WorkflowEndedInvoker;
import io.vanillabp.integration.adapter.spi.workflowstart.BpmsInitiatedStartInvoker;
import io.vanillabp.integration.spi.startup.StartupReport;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * Which call activities get which of the two mappings of {@code Camunda8IdOfTheCaller}, decided by
 * what the application serves. <code>Ordering</code> has one aggregate. <code>Shipping</code>,
 * <code>Packing</code> and <code>Labelling</code> share another one: <code>Packing</code> is the
 * process of a workflow service of its own and reports its start, <code>Labelling</code> is only a
 * part of <code>Shipping</code>. Nobody serves <code>Foreign</code>.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8IdOfTheCallerDeploymentTest {

  private static final String MODULE = "shop";

  private static final Set<String> ON_THE_AGGREGATE_OF_SHIPPING = Set.of("Shipping", "Packing", "Labelling");

  private final List<String> warnings = new ArrayList<>();

  private static String call(
      final String id,
      final String processId,
      final String mappings) {

    return """
        <bpmn:callActivity id="%s">
          <bpmn:extensionElements><zeebe:calledElement processId="%s" />%s</bpmn:extensionElements>
        </bpmn:callActivity>
        """.formatted(id, processId, mappings);

  }

  private static String process(
      final String id,
      final String... calls) {

    return "<bpmn:process id=\"%s\" isExecutable=\"true\">%s</bpmn:process>".formatted(id, String.join("", calls));

  }

  /**
   * Deploys the processes as one file, up to the point where the cluster would be asked.
   *
   * @return The targets of the input mappings per call activity, in their order
   */
  private Map<String, List<String>> targetsAfterWiring(
      final String... processes) {

    final var application = new Camunda8DeploymentServiceTest.NoOpInvoker() {

      @Override
      public boolean isClaimedByAWorkflowService(
          final String workflowModuleId,
          final String bpmnProcessId) {

        return !"Foreign".equals(bpmnProcessId);

      }

      @Override
      public boolean workflowsShareTheWorkflowAggregate(
          final String workflowModuleId,
          final String bpmnProcessId,
          final String otherBpmnProcessId) {

        return ON_THE_AGGREGATE_OF_SHIPPING.contains(bpmnProcessId) && ON_THE_AGGREGATE_OF_SHIPPING
            .contains(otherBpmnProcessId);

      }

      @Override
      public String resolveWorkflowAggregateIdName(
          final String workflowModuleId,
          final String bpmnProcessId) {

        if ("Labelling".equals(bpmnProcessId)) {
          throw new UnsupportedOperationException("nobody needs the name for a process which calls nothing");
        }
        return "id";

      }

    };
    final var starts = mock(BpmsInitiatedStartInvoker.class);
    when(starts.startsAWorkflowOfItsOwn(anyString(), anyString())).thenReturn(true);
    when(starts.startsAWorkflowOfItsOwn(anyString(), eq("Labelling"))).thenReturn(false);

    final var configuration = new Camunda8AdapterConfiguration();
    // an address nothing listens on: nothing here contacts a cluster
    configuration.setRestAddress("http://localhost:65535");
    final var service = DeploymentServiceUnderTest.of(
        "c8", new Camunda8ClientFactory("c8", configuration), TestCollaborators
            .of(application, mock(WorkflowEndedInvoker.class), starts),
        (
            workflowModuleId,
            bpmnProcessId,
            taskDefinition) -> Camunda8JobTimeoutResolver.DEFAULT_JOB_TIMEOUT,
        Duration.ofHours(1),
        adapterId -> configuration);
    final var report = mock(StartupReport.class);
    doAnswer(invocation -> warnings.add(invocation.getArgument(2)))
        .when(report)
        .warn(any(), anyString(), anyString());
    service.setStartupReport(report);
    final var xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
        %s
        </bpmn:definitions>
        """
        .formatted(String.join("\n", processes));
    final var models = service
        .readBpmn(MODULE, "shop.bpmn", new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), true);
    Camunda8ProcessingContext context = null;
    for (final var model : models) {
      context = service.prepareBpmn(MODULE, context, "shop.bpmn", model.getKey(), model.getValue());
    }
    service.wireTheProcessesThisModuleCalls(MODULE, context);

    final var targets = new LinkedHashMap<String, List<String>>();
    models
        .getFirst()
        .getValue()
        .getModelElementsByType(CallActivity.class)
        .forEach(callActivity -> {
          final var mapping = callActivity.getSingleExtensionElement(ZeebeIoMapping.class);
          targets
              .put(callActivity.getId(), mapping == null
                  ? List.of()
                  : mapping
                      .getInputs()
                      .stream()
                      .map(input -> "%s%s".formatted(input.getTarget(), input.getSource()))
                      .toList());
        });
    return targets;

  }

  private static String callerIs(
      final String bpmnProcessId) {

    return "vanillabpCaller={id: id, module: \"%s\", process: \"%s\", variable: \"id\"}".formatted(MODULE,
        bpmnProcessId);

  }

  @Test
  @DisplayName("Every call which can reach a reported start names its direct caller, and only another aggregate needs the copy")
  public void whoGetsWhat() {

    final var targets = targetsAfterWiring(
        process("Ordering", call("ToShipping", "Shipping", ""), call("ToForeign", "Foreign", ""), call(
            "ByExpression", "=which", "")),
        process("Shipping", call("ToPacking", "Packing", ""), call("ToLabelling", "Labelling", "")),
        process("Packing"),
        process("Labelling"),
        process("Foreign", call("NotOurs", "Ordering", "")));

    assertEquals(List.of(callerIs("Ordering"), "id=id"), targets.get("ToShipping"));
    assertEquals(List.of(callerIs("Ordering"), "id=id"), targets.get("ToForeign"));
    assertEquals(List.of(callerIs("Ordering"), "id=id"), targets.get("ByExpression"));
    assertEquals(List.of(callerIs("Shipping")), targets.get("ToPacking"),
        "Packing reports its start. Without the mapping it would be told that Ordering called it");
    assertEquals(List.of(), targets.get("ToLabelling"), "a mere part of its caller reports no start");
    assertEquals(List.of(), targets.get("NotOurs"), "the model of a process nobody claims stays as it is");
    assertEquals(List.of(), warnings);

  }

  @Test
  @DisplayName("A mapped id stays, no caller travels past it, and the start says that it may come back")
  public void anIdTheApplicationMaps() {

    final var targets = targetsAfterWiring(
        process("Ordering", call("ToShipping", "Shipping",
            "<zeebe:ioMapping><zeebe:input source=\"=prepared\" target=\"id\" /></zeebe:ioMapping>")),
        process("Shipping"));

    assertEquals(List.of("vanillabpCaller=null", "id=prepared"), targets.get("ToShipping"));
    assertEquals(1, warnings.size(), warnings::toString);
    assertTrue(warnings.getFirst().contains("'ToShipping' of BPMN process 'Ordering'"), warnings::toString);
    assertTrue(warnings.getFirst().contains("propagateAllChildVariables=\"false\""), warnings::toString);

  }

  @Test
  @DisplayName("The item of a loop which names the called workflow is treated like a mapped id")
  public void anItemWithTheNameOfTheId() {

    final var targets = targetsAfterWiring(
        process("Ordering",
            call("ToShipping", "Shipping", "").replace("</bpmn:callActivity>",
                """
                    <bpmn:multiInstanceLoopCharacteristics>
                      <bpmn:extensionElements><zeebe:loopCharacteristics inputCollection="=orderIds" inputElement="id" /></bpmn:extensionElements>
                    </bpmn:multiInstanceLoopCharacteristics></bpmn:callActivity>""")),
        process("Shipping"));

    assertTrue(targets.get("ToShipping").contains("vanillabpCaller=null"), targets::toString);
    assertTrue(!targets.get("ToShipping").contains("id=id"), targets::toString);
    assertEquals(1, warnings.size(), warnings::toString);
    assertTrue(warnings.getFirst().contains("for example the item of the loop"), warnings::toString);

  }

}
