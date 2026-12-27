package io.vanillabp.camunda8.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the start says about message events nobody serves, while connectors are not allowed. An
 * event with a connector and an event with a worker of somebody else have different ways out.
 * So each event is named in one message only.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8MessageEventsNobodyServesTest {

  private static final String A_CONNECTOR = """
      <bpmn:intermediateThrowEvent id="Event_Mail" zeebe:modelerTemplate="io.camunda.connectors.SendGrid.v2">
        <bpmn:extensionElements><zeebe:taskDefinition type="io.camunda:sendgrid:1" /></bpmn:extensionElements>
        <bpmn:messageEventDefinition id="Mail_Definition" />
      </bpmn:intermediateThrowEvent>
      """;

  private static final String A_PLAIN_EVENT = """
      <bpmn:endEvent id="Event_Confirm">
        <bpmn:extensionElements><zeebe:taskDefinition type="confirm" /></bpmn:extensionElements>
        <bpmn:messageEventDefinition id="Confirm_Definition" />
      </bpmn:endEvent>
      """;

  /**
   * The words only the message about {@code allow-connectors} holds.
   */
  private static final String TOWARDS_ALLOW_CONNECTORS = "vanillabp.adapters.c8.allow-connectors";

  /**
   * The words only the message about {@code implemented-externally} holds.
   */
  private static final String TOWARDS_IMPLEMENTED_EXTERNALLY = "Event_Confirm.implemented-externally=true";

  @Test
  @DisplayName("An event with a connector is sent to allow-connectors, a plain one to implemented-externally")
  public void eachEventIsSentToItsOwnWayOut(
      final CapturedOutput output) {

    final var warnings = warningsAbout(output, A_CONNECTOR + A_PLAIN_EVENT);

    final var aboutConnectors = theOneWith(TOWARDS_ALLOW_CONNECTORS, warnings);
    assertTrue(aboutConnectors.contains("VanillaBP 2.0 did not read"), aboutConnectors);
    assertTrue(aboutConnectors.contains("'Event_Mail'"), aboutConnectors);
    assertTrue(!aboutConnectors.contains("Event_Confirm"), aboutConnectors);

    final var aboutOtherWorkers = theOneWith(TOWARDS_IMPLEMENTED_EXTERNALLY, warnings);
    assertTrue(aboutOtherWorkers.contains("VanillaBP 2.0 did not read"), aboutOtherWorkers);
    assertTrue(!aboutOtherWorkers.contains("Event_Mail"), aboutOtherWorkers);

  }

  @Test
  @DisplayName("An event with a connector alone gets one message")
  public void aConnectorAloneGetsOneMessage(
      final CapturedOutput output) {

    final var warnings = warningsAbout(output, A_CONNECTOR);

    assertEquals(1, warnings.stream().filter(warning -> warning.contains("Event_Mail")).count(), warnings::toString);
    theOneWith(TOWARDS_ALLOW_CONNECTORS, warnings);

  }

  @Test
  @DisplayName("A connector at a service task was a task in 2.0 already, so nothing is said about 2.0")
  public void aServiceTaskIsNothingNew(
      final CapturedOutput output) {

    final var warnings = warningsAbout(output, """
        <bpmn:serviceTask id="Activity_Mail" zeebe:modelerTemplate="io.camunda.connectors.SendGrid.v2">
          <bpmn:extensionElements><zeebe:taskDefinition type="io.camunda:sendgrid:1" /></bpmn:extensionElements>
        </bpmn:serviceTask>
        """);

    final var aboutConnectors = theOneWith(TOWARDS_ALLOW_CONNECTORS, warnings);
    assertTrue(!aboutConnectors.contains("2.0"), aboutConnectors);

  }

  private static String theOneWith(
      final String words,
      final List<String> warnings) {

    final var found = warnings.stream().filter(warning -> warning.contains(words)).toList();
    assertEquals(1, found.size(), () -> "one warning with '%s': %s".formatted(words, warnings));
    return found.getFirst();

  }

  private static List<String> warningsAbout(
      final CapturedOutput output,
      final String elements) {

    final var before = output.getAll().length();
    final var nobodyServesAnything = new Camunda8TaskServedElsewhereGetsNoWorkerTest.Application(Set.of(), Set.of());
    Camunda8TaskServedElsewhereGetsNoWorkerTest
        .wire(
            Camunda8TaskServedElsewhereGetsNoWorkerTest.adapterOf(nobodyServesAnything),
            """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
                  <bpmn:process id="LoanApproval" isExecutable="true">
                %s
                  </bpmn:process>
                </bpmn:definitions>
                """
                .formatted(elements));
    // one record per message, each opened by the name of the adapter
    return List.of(output.getAll().substring(before).split("(?=Camunda8\\[c8]: )"));

  }

}
