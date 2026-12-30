package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * With DEBUG on, a reader follows one workflow from the application to a real cluster and back,
 * on Spring Boot. And nothing louder than DEBUG appears while the application does its normal
 * work.
 * <p>
 * The workflow starts, parks in a task with a <code>&#64;TaskId</code>, and the application
 * completes that task. So the test sees a command of phase two, a delivery which stays open, the
 * check in front of a commit, and a completion.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@SpringBootTest(
    classes = DockerTestApplication.class,
    properties = "spring.config.name=camunda8-it")
public class Camunda8TheTrailIT extends SpringBootTestOnTheSharedCluster {

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(60);

  private static final Duration ASK_EVERY = Duration.ofMillis(100);

  /**
   * A value of the aggregate, shared with the cluster. It must not get into the log.
   */
  private static final String THE_NOTE = "before";

  @Autowired
  private PushDockerWorkflowService workflowService;

  @Autowired
  private PushDockerAggregateRepository repository;

  @Autowired
  private TransactionTemplate transactionTemplate;

  /**
   * Keeps what VanillaBP writes. The lines come from the thread of the test, of the outbox and
   * of the workers.
   */
  private static class WhatWasLogged extends AppenderBase<ILoggingEvent> {

    private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

    @Override
    protected void append(
        final ILoggingEvent event) {

      events.add(event);

    }

  }

  private final WhatWasLogged logged = new WhatWasLogged();

  private final Logger vanillaBp = (Logger) LoggerFactory.getLogger("io.vanillabp");

  private Level levelBefore;

  @BeforeEach
  public void readTheLog() {

    logged.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
    logged.start();
    levelBefore = vanillaBp.getLevel();
    vanillaBp.setLevel(Level.DEBUG);
    vanillaBp.addAppender(logged);

  }

  @AfterEach
  public void leaveTheLogAsItWas() {

    vanillaBp.detachAppender(logged);
    vanillaBp.setLevel(levelBefore);

  }

  /**
   * The trail of one action on one aggregate. The application of this class is shared with
   * other classes, so another workflow may write as well.
   */
  private List<String> trailOf(
      final String action,
      final Long aggregateId) {

    return logged.events
        .stream()
        .filter(event -> event.getLoggerName().equals("io.vanillabp.trail"))
        .map(ILoggingEvent::getFormattedMessage)
        .filter(line -> line.contains("[action=%s,".formatted(action)))
        .filter(line -> line.contains("workflow.aggregate.id=%s".formatted(aggregateId)))
        .toList();

  }

  private static List<String> steps(
      final List<String> trail) {

    return trail
        .stream()
        .map(line -> line.substring(0, line.indexOf(':')))
        .toList();

  }

  private void awaitStep(
      final String action,
      final Long aggregateId,
      final String step) {

    Await
        .until(
            () -> steps(trailOf(action, aggregateId)).contains(step),
            WAIT_AT_MOST,
            ASK_EVERY,
            "the step %s of %s".formatted(step, action),
            () -> String.join("\n", trailOf(action, aggregateId)));

  }

  private static List<String> fromStep(
      final List<String> trail,
      final String step) {

    return trail
        .subList(steps(trail).indexOf(step), trail.size());

  }

  @Test
  @DisplayName("A start, a delivery and a completion are followed to the cluster and back, and nothing is at INFO")
  public void aWorkflowIsFollowedToTheClusterAndBack() {

    final var aggregateId = transactionTemplate
        .execute(status -> workflowService.startWorkflow().getId());
    assertNotNull(aggregateId);
    awaitStep("START_WORKFLOW", aggregateId, "ADAPTER_RETURNED");

    final var start = fromStep(trailOf("START_WORKFLOW", aggregateId), "HANDED_TO_ADAPTER");
    assertEquals(
        List.of("HANDED_TO_ADAPTER", "CALLING_BPMS", "BPMS_ANSWERED", "ADAPTER_RETURNED"),
        steps(start),
        () -> String.join("\n", start));
    assertTrue(start.get(1).startsWith("CALLING_BPMS: CreateProcessInstance of process '"), start.get(1));
    assertTrue(start.get(1).contains("adapter=c8"), start.get(1));
    // the cluster named the workflow, and from there on every line does
    final var answer = start.get(2);
    final var workflowId = answer.replaceFirst("(?s).*: process instance (\\d+) in version.*", "$1");
    assertTrue(answer.contains("workflow.id=%s".formatted(workflowId)), answer);

    // the way back: the lock of the job is renewed, because the task stays open
    awaitStep("TASK_DELIVERY", aggregateId, "BPMS_ANSWERED");
    final var delivery = trailOf("TASK_DELIVERY", aggregateId);
    final var stepsOfTheDelivery = steps(delivery);
    assertTrue(
        stepsOfTheDelivery
            .containsAll(
                List.of("DELIVERED_BY_ADAPTER", "CALLING_USER_CODE", "USER_CODE_RETURNED", "ADAPTER_ANSWERED")),
        () -> String.join("\n", delivery));
    assertEquals(
        List.of("HANDED_BACK_TO_BPMS", "CALLING_BPMS", "BPMS_ANSWERED"),
        stepsOfTheDelivery.subList(stepsOfTheDelivery.indexOf("ADAPTER_ANSWERED") + 1, stepsOfTheDelivery.size()),
        () -> String.join("\n", delivery));
    delivery
        .forEach(line -> {
          assertTrue(line.contains("workflow.id=%s".formatted(workflowId)), line);
          assertTrue(line.contains("task.definition=awaitPush"), line);
        });
    // the job itself is known before its aggregate is read
    final var taskId = repository.findById(aggregateId).orElseThrow().getTaskIds();
    assertTrue(
        logged.events
            .stream()
            .map(ILoggingEvent::getFormattedMessage)
            .anyMatch(line -> line
                .startsWith("RECEIVED_FROM_BPMS: task job %s of type".formatted(taskId)) && line
                    .contains("workflow.id=%s".formatted(workflowId))));

    transactionTemplate.executeWithoutResult(status -> workflowService.completeAwaitPush(aggregateId, taskId));
    awaitStep("COMPLETE_TASK", aggregateId, "ADAPTER_RETURNED");

    // the check in front of the commit runs after the call returned, and still names it
    final var completion = trailOf("COMPLETE_TASK", aggregateId);
    final var probe = completion
        .stream()
        .filter(line -> line.startsWith("CALLING_BPMS: UpdateJobTimeout as a probe of job %s [".formatted(taskId)))
        .findFirst()
        .orElseThrow(() -> new AssertionError(String.join("\n", completion)));
    assertTrue(probe.contains("task.id=%s".formatted(taskId)), probe);
    final var dispatched = fromStep(completion, "HANDED_TO_ADAPTER");
    assertEquals(
        List.of("HANDED_TO_ADAPTER", "CALLING_BPMS", "BPMS_ANSWERED", "ADAPTER_RETURNED"),
        steps(dispatched),
        () -> String.join("\n", dispatched));
    assertTrue(dispatched.get(1).startsWith("CALLING_BPMS: CompleteJob %s [".formatted(taskId)), dispatched.get(1));

    logged.events
        .stream()
        .filter(event -> event.getLoggerName().equals("io.vanillabp.trail"))
        .map(ILoggingEvent::getFormattedMessage)
        .forEach(line -> assertFalse(line.contains("'%s'".formatted(THE_NOTE)), "a value is in the log: "
            + line));
    assertEquals(
        List.of(),
        logged.events
            .stream()
            .filter(event -> event.getLevel().isGreaterOrEqual(Level.INFO))
            .map(event -> "%s %s %s".formatted(event.getLevel(), event.getLoggerName(), event.getFormattedMessage()))
            .toList(),
        "normal work says nothing louder than DEBUG");

  }

}
