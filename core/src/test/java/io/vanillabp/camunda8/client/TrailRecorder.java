package io.vanillabp.camunda8.client;

import java.util.List;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.vanillabp.integration.spi.observability.DebugTrail;

/**
 * Keeps the lines of the trail which one test writes.
 */
public class TrailRecorder implements BeforeEachCallback, AfterEachCallback {

  private final Logger logger = (Logger) LoggerFactory.getLogger(DebugTrail.LOGGER_NAME);

  private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

  @Override
  public void beforeEach(
      final ExtensionContext context) {

    logged.start();
    logger.setLevel(Level.DEBUG);
    logger.addAppender(logged);

  }

  @Override
  public void afterEach(
      final ExtensionContext context) {

    logger.detachAppender(logged);
    logger.setLevel(null);

  }

  /**
   * Sets another level until the end of the test.
   *
   * @param level The level
   */
  public void level(
      final Level level) {

    logger.setLevel(level);

  }

  /**
   * Forgets what was written so far.
   */
  public void clear() {

    logged.list.clear();

  }

  /**
   * The lines of the trail.
   *
   * @return The lines, in the order they were written
   */
  public List<String> lines() {

    return logged.list
        .stream()
        .map(ILoggingEvent::getFormattedMessage)
        .toList();

  }

  /**
   * The names of the steps.
   *
   * @return The steps, in the order they were taken
   */
  public List<String> steps() {

    return lines()
        .stream()
        .map(line -> line.substring(0, line.indexOf(':')))
        .toList();

  }

  @Override
  public String toString() {

    return String.join("\n", lines());

  }

}
