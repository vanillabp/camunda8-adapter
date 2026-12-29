package io.vanillabp.camunda8.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;

import io.vanillabp.camunda8.Camunda8ProcessingContext;
import io.vanillabp.camunda8.TestCollaborators;
import io.vanillabp.camunda8.TestScoping;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8ClientFactory;
import io.vanillabp.camunda8.wiring.Camunda8JobTimeoutResolver;
import io.vanillabp.integration.adapter.migration.config.AdapterConfigProperties;
import io.vanillabp.integration.adapter.migration.config.MigrationAdapterProperties;
import io.vanillabp.integration.adapter.migration.processservice.MigrationProcessService;
import io.vanillabp.integration.adapter.migration.startup.StartupFindings;
import io.vanillabp.integration.adapter.migration.workflowtask.WorkflowTaskRegistry;
import io.vanillabp.integration.adapter.spi.NameClashAvoidance;
import io.vanillabp.integration.adapter.spi.version.DeployedProcessVersion;
import io.vanillabp.integration.adapter.spi.version.ProcessVersionCatalog;
import io.vanillabp.integration.spi.TransactionRunner;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;
import io.vanillabp.spi.service.BpmnProcess;
import io.vanillabp.spi.service.MultiInstanceElement;
import io.vanillabp.spi.service.WorkflowService;
import io.vanillabp.spi.service.WorkflowTask;

/**
 * A method which names a multi-instance element its task never runs in gets <code>null</code>
 * for the item, always. The platform warns about it, and this adapter tells it which elements
 * each task runs in. The real registry of the platform draws the verdict here, over models
 * this adapter reads.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8HandlerNamesAnElementOfAnotherBranchTest {

  private static final String MODULE = "shop";

  private static final String FILE = "shop.bpmn";

  private static final String ADAPTER = "c8";

  public static class Order {
  }

  /** Names the element of the branch next to its own. */
  @WorkflowService(workflowAggregateClass = Order.class, bpmnProcess = @BpmnProcess(bpmnProcessId = "Shipping"))
  public static class TheWrongBranch {

    @WorkflowTask(taskDefinition = "pack")
    public void pack(
        @MultiInstanceElement("PerInvoice") final String invoice) {

    }

    @WorkflowTask(taskDefinition = "print")
    public void print(
        @MultiInstanceElement("PerInvoice") final String invoice) {

    }

  }

  /** Names an element of the process which calls the one its task is in. */
  @WorkflowService(
      workflowAggregateClass = Order.class,
      bpmnProcess = @BpmnProcess(bpmnProcessId = "Shipping"),
      secondaryBpmnProcesses = @BpmnProcess(bpmnProcessId = "Packing"))
  public static class AnElementOfTheCaller {

    @WorkflowTask(taskDefinition = "wrap")
    public void wrap(
        @MultiInstanceElement("PerParcel") final String parcel) {

    }

  }

  private static String perItem(
      final String elementId,
      final String content) {

    return """
        <bpmn:subProcess id="%s">
          <bpmn:multiInstanceLoopCharacteristics>
            <bpmn:extensionElements>
              <zeebe:loopCharacteristics inputCollection="=items" inputElement="item" />
            </bpmn:extensionElements>
          </bpmn:multiInstanceLoopCharacteristics>
          %s
        </bpmn:subProcess>
        """.formatted(elementId, content);

  }

  private static String task(
      final String taskDefinition) {

    return """
        <bpmn:serviceTask id="Activity_%1$s">
          <bpmn:extensionElements><zeebe:taskDefinition type="%1$s" /></bpmn:extensionElements>
        </bpmn:serviceTask>
        """.formatted(taskDefinition);

  }

  private static String process(
      final String bpmnProcessId,
      final String content) {

    return "<bpmn:process id=\"%s\" isExecutable=\"true\">%s</bpmn:process>".formatted(bpmnProcessId, content);

  }

  @Test
  @DisplayName("A method which names the element of another branch is warned about")
  public void anElementOfAnotherBranch() {

    final var findings = findingsOf(
        TheWrongBranch.class,
        process("Shipping", perItem("PerParcel", task("pack")) + perItem("PerInvoice", task("print"))));

    assertEquals(1, findings.size(), findings::toString);
    assertTrue(findings.getFirst().scope().contains("pack"), findings.getFirst().scope());
    final var message = findings.getFirst().message();
    assertTrue(message.contains("reads the item of multi-instance element 'PerInvoice'"), message);
    assertTrue(message.contains("in 'PerParcel'"), message);

  }

  @Test
  @DisplayName("An element of the calling process, across a call activity, is not reported")
  public void anElementOfTheCallingProcess() {

    final var findings = findingsOf(
        AnElementOfTheCaller.class,
        process("Shipping", perItem("PerParcel", """
            <bpmn:callActivity id="CallPacking">
              <bpmn:extensionElements><zeebe:calledElement processId="Packing" /></bpmn:extensionElements>
            </bpmn:callActivity>
            """)),
        process("Packing", task("wrap")));

    assertEquals(List.of(), findings);

  }

  private static List<StartupFindings.Finding> findingsOf(
      final Class<?> serviceClass,
      final String... processes) {

    final var properties = new MigrationAdapterProperties();
    properties.setAdapters(Map.of(ADAPTER, AdapterConfigProperties.ofType("camunda8")));
    final var registry = new ARegistryWithoutACluster(properties);
    final var declared = serviceClass.getAnnotation(WorkflowService.class);
    register(registry, serviceClass, declared.bpmnProcess().bpmnProcessId());
    for (final var secondary : declared.secondaryBpmnProcesses()) {
      register(registry, serviceClass, secondary.bpmnProcessId());
    }

    final var configuration = new Camunda8AdapterConfiguration();
    // an address nothing listens on: nothing here contacts a cluster
    configuration.setRestAddress("http://localhost:65535");
    final var scoping = TestScoping.of(NameClashAvoidance.BY_ADAPTER);
    final var service = DeploymentServiceUnderTest.of(
        ADAPTER, new Camunda8ClientFactory(ADAPTER, configuration), TestCollaborators.of(registry, scoping),
        (
            workflowModuleId,
            bpmnProcessId,
            taskDefinition) -> Camunda8JobTimeoutResolver.DEFAULT_JOB_TIMEOUT,
        Duration.ofHours(1),
        adapterId -> configuration, scoping);
    final var xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
        %s
        </bpmn:definitions>
        """
        .formatted(String.join("\n", processes));
    final var models = service
        .readBpmn(MODULE, FILE, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), true);
    Camunda8ProcessingContext context = null;
    for (final var model : models) {
      context = service.prepareBpmn(MODULE, context, FILE, model.getKey(), model.getValue());
    }
    for (final var model : models) {
      service.wireBpmn(MODULE, FILE, model.getKey(), model.getValue(), context);
      registry.registerDeployedVersion(ADAPTER, MODULE, model.getKey(), "3");
    }
    registry.resolveProcessVersions(MODULE);
    return properties
        .startupFindings()
        .findings()
        .stream()
        .filter(finding -> finding.message().contains("reads the item of multi-instance element"))
        .toList();

  }

  @SuppressWarnings({
      "unchecked", "rawtypes"
  })
  private static void register(
      final WorkflowTaskRegistry registry,
      final Class<?> serviceClass,
      final String bpmnProcessId) {

    final var processService = Mockito.mock(MigrationProcessService.class);
    Mockito.when(processService.getWorkflowAggregateClass()).thenReturn((Class) Order.class);
    registry
        .registerWorkflowService(MODULE, bpmnProcessId, serviceClass, () -> null, type -> null, processService);

  }

  /**
   * The registry of the platform, with a list of versions which holds the deployed one only.
   * The list of this adapter would ask the cluster.
   */
  private static class ARegistryWithoutACluster extends WorkflowTaskRegistry {

    ARegistryWithoutACluster(
        final MigrationAdapterProperties properties) {

      super(new NoTransaction(), null, List.of(), properties);

    }

    @Override
    public void registerProcessVersions(
        final String adapterId,
        final String workflowModuleId,
        final String bpmnProcessId,
        final ProcessVersionCatalog catalog) {

      super.registerProcessVersions(
          adapterId, workflowModuleId, bpmnProcessId, new OnlyTheDeployedVersion());

    }

  }

  private static class OnlyTheDeployedVersion implements ProcessVersionCatalog {

    @Override
    public List<DeployedProcessVersion> deployedVersionsOf(
        final String workflowModuleId,
        final String bpmnProcessId) {

      return List.of(DeployedProcessVersion.of("3"));

    }

    @Override
    public DeployedProcessVersion resolveVersion(
        final String workflowModuleId,
        final String bpmnProcessId,
        final String versionOrVersionTag) {

      return null;

    }

  }

  private static class NoTransaction implements TransactionRunner {

    @Override
    public <T> T requireNew(
        final Supplier<T> work) {

      return work.get();

    }

    @Override
    public <T> T inCurrent(
        final Supplier<T> work) {

      return work.get();

    }

    @Override
    public boolean isRollbackOnly() {

      return false;

    }

  }

}
