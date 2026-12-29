package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.api.worker.JobWorkerBuilderStep1.JobWorkerBuilderStep3;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the 8.9 line does with <code>stream-inactivity-timeout</code>.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8StreamInactivityTest {

  @Test
  @DisplayName("The client of this line has no inactivity timeout, so the worker is left alone")
  public void whatThisLineDoesWithTheKey() {

    final var builder = mock(JobWorkerBuilderStep3.class, RETURNS_SELF);

    assertFalse(Camunda8StreamInactivity.supportedByThisLine());
    assertSame(builder, Camunda8StreamInactivity.apply(builder, Duration.ofMinutes(5)));
    assertTrue(mockingDetails(builder).getInvocations().isEmpty());

  }

}
