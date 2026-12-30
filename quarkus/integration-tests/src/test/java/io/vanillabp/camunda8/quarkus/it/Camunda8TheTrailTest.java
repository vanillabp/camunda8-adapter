package io.vanillabp.camunda8.quarkus.it;

import static io.vanillabp.integration.test.utils.TestCoverageUtils.testCoverageJavaAgent;
import static io.vanillabp.integration.test.utils.TestJvmArgs.quarkusProdModeTestDefaults;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.containers.GenericContainer;

import io.quarkus.test.QuarkusProdModeTest;
import io.restassured.RestAssured;
import io.vanillabp.camunda8.test.ClusterUnderTest;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.OneFreePortPerJvm;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * With DEBUG on, a reader follows one workflow from the application to a real cluster and back,
 * on Quarkus. And nothing louder than DEBUG appears while the application does its normal work.
 * <p>
 * The application runs in a JVM of its own, so the test reads its log file. It is the small
 * application of {@link Camunda8RestartDeliveryTest}, with one workflow of one task.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8TheTrailTest {

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(60);

  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  private static final Path LOG_FILE = Path
      .of("target", "c8-trail-application.log")
      .toAbsolutePath();

  static final GenericContainer<?> CAMUNDA = ClusterUnderTest.cluster("trail-cluster");

  /*
   * Started here and not by the Testcontainers extension. The runtime properties below need the
   * mapped ports, and they are read while the field is initialized.
   */
  static {
    CAMUNDA.start();
  }

  private static final int HTTP_PORT = OneFreePortPerJvm.getPort();

  @RegisterExtension
  static final QuarkusProdModeTest prodModeTest = new QuarkusProdModeTest()
      .withApplicationRoot(jar -> jar
          .addPackage("io.vanillabp.camunda8.quarkus.test.restart")
          .addAsResource("c8-restart/application.yaml", "application.yaml")
          .addAsResource("c8-restart/processes/restart.bpmn", "c8-restart/processes/restart.bpmn")
          .addAsResource("workflow-module-descriptor/workflow-module", "META-INF/workflow-module"))
      .setJVMArgs(testCoverageJavaAgent(quarkusProdModeTestDefaults()))
      .setRun(true)
      .setRuntimeProperties(Map
          .of(
              "quarkus.http.port",
              Integer.toString(HTTP_PORT),
              "vanillabp.adapters.c8.rest-address",
              "http://%s:%d".formatted(CAMUNDA.getHost(), CAMUNDA.getMappedPort(8080)),
              "vanillabp.adapters.c8.grpc-address",
              "http://%s:%d".formatted(CAMUNDA.getHost(), CAMUNDA.getMappedPort(26500)),
              "quarkus.log.category.\"io.vanillabp\".level",
              "DEBUG",
              "quarkus.log.file.enabled",
              "true",
              "quarkus.log.file.path",
              LOG_FILE.toString(),
              // the level and the whole name of the logger, so the test can tell the lines apart
              "quarkus.log.file.format",
              "%p|%c|%m%n"));

  private static List<String> applicationLog() {

    try {
      return Files.readAllLines(LOG_FILE);
    } catch (final IOException e) {
      throw new UncheckedIOException("Cannot read the log of the application under test", e);
    }

  }

  private static List<String> trailSince(
      final int line,
      final String action) {

    final var trail = "DEBUG|io.vanillabp.trail|";
    return applicationLog()
        .stream()
        .skip(line)
        .filter(logged -> logged.startsWith(trail) && logged.contains("[action=%s,".formatted(action)))
        .map(logged -> logged.substring(trail.length()))
        .toList();

  }

  private static List<String> steps(
      final List<String> trail) {

    return trail
        .stream()
        .map(line -> line.substring(0, line.indexOf(':')))
        .toList();

  }

  private static void awaitStep(
      final int since,
      final String action,
      final String step) {

    Await
        .until(
            () -> steps(trailSince(since, action)).contains(step),
            WAIT_AT_MOST,
            ASK_EVERY,
            "the step %s of %s".formatted(step, action),
            () -> String.join("\n", trailSince(since, action)));

  }

  @Test
  @DisplayName("A start and a delivery are followed to the cluster and back, and nothing is at INFO")
  public void aWorkflowIsFollowedToTheClusterAndBack() {

    final var normalWorkBegins = applicationLog().size();
    RestAssured
        .given()
        .baseUri("http://localhost")
        .port(HTTP_PORT)
        .post("/restart/start")
        .then()
        .statusCode(204);
    awaitStep(normalWorkBegins, "START_WORKFLOW", "ADAPTER_RETURNED");
    awaitStep(normalWorkBegins, "TASK_DELIVERY", "BPMS_ANSWERED");

    final var start = trailSince(normalWorkBegins, "START_WORKFLOW");
    final var handedOver = start.subList(steps(start).indexOf("HANDED_TO_ADAPTER"), start.size());
    assertEquals(
        List.of("HANDED_TO_ADAPTER", "CALLING_BPMS", "BPMS_ANSWERED", "ADAPTER_RETURNED"),
        steps(handedOver),
        () -> String.join("\n", start));
    assertTrue(
        handedOver.get(1).startsWith("CALLING_BPMS: CreateProcessInstance of process '"),
        handedOver.get(1));
    final var answer = handedOver.get(2);
    final var workflowId = answer.replaceFirst(".*: process instance (\\d+) in version.*", "$1");
    assertTrue(answer.contains("workflow.id=%s".formatted(workflowId)), answer);

    final var delivery = trailSince(normalWorkBegins, "TASK_DELIVERY");
    final var stepsOfTheDelivery = steps(delivery);
    assertEquals("RECEIVED_FROM_BPMS", stepsOfTheDelivery.getFirst(), () -> String.join("\n", delivery));
    assertTrue(
        stepsOfTheDelivery
            .containsAll(List.of("DELIVERED_BY_ADAPTER", "CALLING_USER_CODE", "USER_CODE_RETURNED")),
        () -> String.join("\n", delivery));
    assertEquals(
        List.of("ADAPTER_ANSWERED", "HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        stepsOfTheDelivery.subList(stepsOfTheDelivery.indexOf("ADAPTER_ANSWERED"), stepsOfTheDelivery.size()),
        () -> String.join("\n", delivery));
    delivery
        .forEach(line -> {
          assertTrue(line.contains("adapter=c8"), line);
          assertTrue(line.contains("task.definition=restartTask"), line);
          assertTrue(line.contains("workflow.id=%s".formatted(workflowId)), line);
          assertFalse(line.contains("served"), "a value of the aggregate is in the log: "
              + line);
        });

    assertEquals(
        List.of(),
        applicationLog()
            .stream()
            .skip(normalWorkBegins)
            .filter(line -> line.matches("(INFO|WARN|ERROR|FATAL)\\|io\\.vanillabp.*"))
            .toList(),
        "normal work says nothing louder than DEBUG");

  }

}
