package io.vanillabp.camunda8.springboot.messageevents;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the cluster does with a {@code zeebe:taskDefinition} on a throwing event which is no
 * message event. It takes the model and runs the event without a job.
 * <p>
 * The adapter relies on this. It reads a task definition only on message events, so nobody is
 * asked for a method there. Should the cluster start to create a job for one of these events,
 * the workflow below waits for ever and this test fails. The adapter then has to read that
 * event as well.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8ThrowingEventsWithoutAJobCanaryIT extends TestOnTheSharedCluster {

  private static final String A_MODEL_WITH_TASK_DEFINITIONS_THE_CLUSTER_IGNORES = """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="Definitions_without_a_job" targetNamespace="http://bpmn.io/schema/bpmn">
        <bpmn:signal id="Signal_Nobody" name="nobodyListensToThisSignal" />
        <bpmn:process id="ThrowingEventsWithoutAJob" isExecutable="true">
          <bpmn:startEvent id="Start"><bpmn:outgoing>f1</bpmn:outgoing></bpmn:startEvent>
          <bpmn:sequenceFlow id="f1" sourceRef="Start" targetRef="PlainThrowEvent" />
          <bpmn:intermediateThrowEvent id="PlainThrowEvent">
            <bpmn:extensionElements><zeebe:taskDefinition type="nobodyServesThis" /></bpmn:extensionElements>
            <bpmn:incoming>f1</bpmn:incoming>
            <bpmn:outgoing>f2</bpmn:outgoing>
          </bpmn:intermediateThrowEvent>
          <bpmn:sequenceFlow id="f2" sourceRef="PlainThrowEvent" targetRef="SignalThrowEvent" />
          <bpmn:intermediateThrowEvent id="SignalThrowEvent">
            <bpmn:extensionElements><zeebe:taskDefinition type="nobodyServesThis" /></bpmn:extensionElements>
            <bpmn:incoming>f2</bpmn:incoming>
            <bpmn:outgoing>f3</bpmn:outgoing>
            <bpmn:signalEventDefinition id="SignalDefinition" signalRef="Signal_Nobody" />
          </bpmn:intermediateThrowEvent>
          <bpmn:sequenceFlow id="f3" sourceRef="SignalThrowEvent" targetRef="PlainEndEvent" />
          <bpmn:endEvent id="PlainEndEvent">
            <bpmn:extensionElements><zeebe:taskDefinition type="nobodyServesThis" /></bpmn:extensionElements>
            <bpmn:incoming>f3</bpmn:incoming>
          </bpmn:endEvent>
        </bpmn:process>
      </bpmn:definitions>
      """;

  @Test
  @DisplayName("A plain and a signal throwing event run without a job, whatever they carry")
  public void theClusterCreatesNoJob() {

    try (var client = CamundaClient
        .newClientBuilder()
        .preferRestOverGrpc(true)
        .restAddress(URI.create(restAddress()))
        .grpcAddress(URI.create(grpcAddress()))
        .build()) {
      client
          .newDeployResourceCommand()
          .addResourceStringUtf8(A_MODEL_WITH_TASK_DEFINITIONS_THE_CLUSTER_IGNORES, "throwing-events.bpmn")
          .send()
          .join();
      final var instanceKey = client
          .newCreateInstanceCommand()
          .bpmnProcessId("ThrowingEventsWithoutAJob")
          .latestVersion()
          .send()
          .join()
          .getProcessInstanceKey();
      Await.until(
          () -> client
              .newProcessInstanceSearchRequest()
              .filter(filter -> filter.processInstanceKey(instanceKey))
              .send()
              .join()
              .items()
              .stream()
              .anyMatch(instance -> instance.getState() == ProcessInstanceState.COMPLETED),
          Duration.ofSeconds(60), Duration.ofMillis(200),
          "the workflow to run through three events which carry a task definition");
    }

  }

}
