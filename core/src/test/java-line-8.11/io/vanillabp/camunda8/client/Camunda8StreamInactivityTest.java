package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.api.worker.JobWorkerBuilderStep1.JobWorkerBuilderStep3;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the 8.11 line does with <code>stream-inactivity-timeout</code>.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8StreamInactivityTest {

  @Test
  @DisplayName("The client of this line gets the inactivity timeout")
  public void whatThisLineDoesWithTheKey() {

    final var builder = mock(JobWorkerBuilderStep3.class, RETURNS_SELF);

    assertTrue(Camunda8StreamInactivity.supportedByThisLine());
    assertSame(builder, Camunda8StreamInactivity.apply(builder, Duration.ofMinutes(5)));
    verify(builder).streamInactivityTimeout(Duration.ofMinutes(5));

  }

}
