package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import io.vanillabp.camunda8.springboot.SpringBootTestOnTheSharedCluster;
import io.vanillabp.camunda8.test.Asking;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * End-to-end test of an event subprocess against a real Camunda 8.
 * <p>
 * Its start event fires on a timer, so it looks like a start which the cluster decides on.
 * It is not. The workflow already runs, and it has the aggregate which the application gave
 * it at the start. So the application serves that start event with no
 * <code>&#64;WorkflowStartedByBpms</code> method, and the deployment of this model still has
 * to boot.
 * <p>
 * What runs afterwards proves the second half. The event subprocess takes the workflow
 * over, and the task inside it is handed the aggregate which the application created.
 * <p>
 * An event subprocess may also start on a message. Its subscription belongs to the running
 * workflow, so Camunda 8 needs a correlation key for it, like for an intermediate catch
 * event. The model below carries none, and the application correlates by its aggregate. So
 * the adapter has to add the key.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@SpringBootTest(
    classes = DockerTestApplication.class,
    properties = "spring.config.name=camunda8-it")
public class Camunda8EventSubprocessIT extends SpringBootTestOnTheSharedCluster {

  /**
   * How often a wait of this class asks again. It is the interval its own wait loop had.
   */
  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  /**
   * The workflow instance is created after the commit (phase two). The event subprocess waits two
   * more seconds, and then the job worker polls.
   */
  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(180);

  @Autowired
  private EventSubprocessDockerWorkflowService workflowService;

  @Autowired
  private EventSubprocessDockerAggregateRepository repository;

  @Autowired
  private MessageEventSubprocessDockerWorkflowService messageWorkflowService;

  @Autowired
  private MessageEventSubprocessDockerAggregateRepository messageRepository;

  @Autowired
  private TransactionTemplate transactionTemplate;

  @Test
  @DisplayName("the event subprocess takes the workflow over and its task gets the aggregate of that workflow")
  public void theEventSubprocessRunsAgainstTheAggregateOfTheRunningWorkflow() throws Exception {

    final var aggregateId = transactionTemplate
        .execute(status -> workflowService.startWorkflow().getId());
    assertNotNull(aggregateId);

    Await.until(
        Asking.atMostEvery(ASK_EVERY, () -> "recordTakeOver".equals(
            repository
                .findById(aggregateId)
                .map(EventSubprocessDockerAggregate::getProcessedBy)
                .orElse(null))),
        WAIT_AT_MOST,
        "the event subprocess to take the workflow over");

  }

  @Test
  @DisplayName("a message correlated by the aggregate starts the event subprocesses whose model names no correlation key")
  public void aMessageStartsTheEventSubprocessesOfTheRunningWorkflow() throws Exception {

    final var aggregateId = transactionTemplate
        .execute(status -> messageWorkflowService.startWorkflow().getId());
    assertNotNull(aggregateId);

    // the event subprocess which does not interrupt the workflow. It runs next to the
    // waiting token, so the workflow still waits afterwards
    transactionTemplate.executeWithoutResult(status -> messageWorkflowService
        .correlate(messageRepository.findById(aggregateId).orElseThrow(), "C8NoteAdded"));
    Await.until(
        Asking.atMostEvery(ASK_EVERY, () -> "note;".equals(
            messageRepository
                .findById(aggregateId)
                .map(MessageEventSubprocessDockerAggregate::getNotes)
                .orElse(null))),
        WAIT_AT_MOST,
        "the message to start the event subprocess which does not interrupt the workflow");

    // the event subprocess which takes the workflow over
    transactionTemplate.executeWithoutResult(status -> messageWorkflowService
        .correlate(messageRepository.findById(aggregateId).orElseThrow(), "C8TakeOver"));
    Await.until(
        Asking.atMostEvery(ASK_EVERY, () -> "recordMessageTakeOver".equals(
            messageRepository
                .findById(aggregateId)
                .map(MessageEventSubprocessDockerAggregate::getTakenOverBy)
                .orElse(null))),
        WAIT_AT_MOST,
        "the message to start the event subprocess which takes the workflow over");
    assertEquals(
        "note;",
        messageRepository.findById(aggregateId).orElseThrow().getNotes(),
        "the note was recorded once, so the take-over message did not start the other event "
            + "subprocess");

  }

}
