package io.vanillabp.camunda8.wiring;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.vanillabp.camunda8.TestScoping;
import io.vanillabp.integration.adapter.spi.NameClashAvoidance;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * Which throwing events of a model are tasks. A message throw event and a message end event
 * with a job type are, and no other throwing event is.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8MessageEventTasksTest {

  private static final String A_MESSAGE_THROW_EVENT = """
          <bpmn:intermediateThrowEvent id="Event_Notify">
            <bpmn:extensionElements><zeebe:taskDefinition type="notify" /></bpmn:extensionElements>
            <bpmn:messageEventDefinition id="Notify_Definition" />
          </bpmn:intermediateThrowEvent>
      """;

  private static final String A_MESSAGE_END_EVENT = """
          <bpmn:endEvent id="Event_Confirm">
            <bpmn:extensionElements><zeebe:taskDefinition type="confirm" /></bpmn:extensionElements>
            <bpmn:messageEventDefinition id="Confirm_Definition" />
          </bpmn:endEvent>
      """;

  private static final String A_CONNECTOR_AT_A_MESSAGE_END_EVENT = """
          <bpmn:endEvent id="Event_Mail" zeebe:modelerTemplate="io.camunda.connectors.SendGrid.v2">
            <bpmn:extensionElements><zeebe:taskDefinition type="io.camunda:sendgrid:1" /></bpmn:extensionElements>
            <bpmn:messageEventDefinition id="Mail_Definition" />
          </bpmn:endEvent>
      """;

  @Test
  @DisplayName("Message throw and end events are tasks after the service-like tasks, at any depth")
  public void messageEventsAreTasks() {

    final var tasks = Camunda8TaskWiring
        .tasksOf(
            model(
                A_MESSAGE_THROW_EVENT
                    + """
                            <bpmn:serviceTask id="Activity_Check">
                              <bpmn:extensionElements><zeebe:taskDefinition type="check" /></bpmn:extensionElements>
                            </bpmn:serviceTask>
                            <bpmn:subProcess id="Sub">
                        """
                    + A_MESSAGE_END_EVENT
                    + "</bpmn:subProcess>"),
            "TestProcess", false);

    assertEquals(
        List.of("Activity_Check:check", "Event_Notify:notify", "Event_Confirm:confirm"),
        namesOf(tasks));

  }

  @Test
  @DisplayName("The message events among the tasks are found again by the model")
  public void messageEventsAreToldFromOtherTasks() {

    final var model = model(
        A_MESSAGE_THROW_EVENT + A_MESSAGE_END_EVENT + """
                <bpmn:sendTask id="Activity_Send">
                  <bpmn:extensionElements><zeebe:taskDefinition type="send" /></bpmn:extensionElements>
                </bpmn:sendTask>
            """);

    assertEquals(
        List.of("Event_Notify:notify", "Event_Confirm:confirm"),
        namesOf(Camunda8TaskWiring
            .messageEventsAmong(model, Camunda8TaskWiring.tasksOf(model, "TestProcess", false))));

  }

  @Test
  @DisplayName("Other throwing events and a message the cluster publishes are no tasks")
  public void eventsWithoutAJobAreNoTasks() {

    final var tasks = Camunda8TaskWiring
        .tasksOf(
            model("""
                    <bpmn:intermediateThrowEvent id="Event_Plain">
                      <bpmn:extensionElements><zeebe:taskDefinition type="plain" /></bpmn:extensionElements>
                    </bpmn:intermediateThrowEvent>
                    <bpmn:intermediateThrowEvent id="Event_Signal">
                      <bpmn:extensionElements><zeebe:taskDefinition type="signal" /></bpmn:extensionElements>
                      <bpmn:signalEventDefinition id="Signal_Definition" />
                    </bpmn:intermediateThrowEvent>
                    <bpmn:intermediateThrowEvent id="Event_Published">
                      <bpmn:extensionElements><zeebe:publishMessage correlationKey="=id" /></bpmn:extensionElements>
                      <bpmn:messageEventDefinition id="Published_Definition" />
                    </bpmn:intermediateThrowEvent>
                    <bpmn:endEvent id="Event_End">
                      <bpmn:extensionElements><zeebe:taskDefinition type="end" /></bpmn:extensionElements>
                    </bpmn:endEvent>
                """),
            "TestProcess", false);

    assertEquals(List.of(), namesOf(tasks));

  }

  @Test
  @DisplayName("A connector at a message event is left to its runtime where connectors are allowed")
  public void aConnectorAtAMessageEventIsLeftAlone() {

    final var model = model(A_MESSAGE_THROW_EVENT + A_CONNECTOR_AT_A_MESSAGE_END_EVENT);

    assertEquals(
        List.of("Event_Notify:notify"),
        namesOf(Camunda8TaskWiring.tasksOf(model, "TestProcess", true)));
    assertEquals(
        List.of("Event_Notify:notify", "Event_Mail:io.camunda:sendgrid:1"),
        namesOf(Camunda8TaskWiring.tasksOf(model, "TestProcess", false)));

  }

  @Test
  @DisplayName("A job type written as an expression is found at a message event")
  public void anExpressionAtAMessageEventIsFound() {

    final var found = Camunda8TaskWiring
        .jobTypesWrittenAsAnExpressionOf(
            model(A_MESSAGE_THROW_EVENT.replace("\"notify\"", "\"=jobType\"")), "TestProcess", false);

    assertEquals(
        List.of("zeebe:taskDefinition type of 'Event_Notify' (=jobType)"),
        found.stream().map(Camunda8TaskWiring.JobTypeWrittenAsAnExpression::describe).toList());

  }

  @Test
  @DisplayName("Under use-prefix the task carries the same prefixed job type as the model")
  public void thePrefixReachesTheTask() {

    final var model = model(A_MESSAGE_END_EVENT);
    final var scoping = TestScoping.of(NameClashAvoidance.USE_PREFIX);
    Camunda8Scoping.apply(model, "test-module", "c8", scoping, null, null);

    final var processId = scoping.scopedProcessId("test-module", "TestProcess", "c8");
    assertEquals(
        List
            .of("Event_Confirm:"
                + scoping.scopedTaskDefinition("test-module", "TestProcess", "confirm", "c8")),
        namesOf(Camunda8TaskWiring.tasksOf(model, processId, false)));

  }

  private static List<String> namesOf(
      final List<Camunda8TaskWiring.Camunda8TaskToWire> tasks) {

    return tasks
        .stream()
        .map(task -> "%s:%s".formatted(task.activityId(), task.taskDefinition()))
        .toList();

  }

  private static BpmnModelInstance model(
      final String processContent) {

    final var xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
          <bpmn:process id="TestProcess" isExecutable="true">
        %s
          </bpmn:process>
        </bpmn:definitions>
        """
        .formatted(processContent);
    return Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

  }

}
