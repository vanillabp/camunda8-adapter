package io.vanillabp.camunda8.springboot.shutdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8Drain;
import io.vanillabp.camunda8.deployment.Camunda8DeploymentService;
import io.vanillabp.camunda8.springboot.shutdown.one.ShutdownOneAggregateRepository;
import io.vanillabp.camunda8.springboot.shutdown.one.ShutdownOneWorkflowService;
import io.vanillabp.camunda8.springboot.shutdown.three.ShutdownThreeAggregateRepository;
import io.vanillabp.camunda8.springboot.shutdown.three.ShutdownThreeWorkflowService;
import io.vanillabp.camunda8.springboot.shutdown.two.ShutdownTwoAggregateRepository;
import io.vanillabp.camunda8.springboot.shutdown.two.ShutdownTwoWorkflowService;
import io.vanillabp.camunda8.test.ClusterUnderTest;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The shutdown of an application with three real workflow modules, against a real cluster.
 * <p>
 * On Spring Boot a workflow module is a classpath root. So the three modules are three jars,
 * each with its own <code>META-INF/workflow-module</code>, its own aggregate, workflow service
 * and model. This class boots them as one application, lets each module serve a workflow, and
 * then closes the application.
 * <p>
 * The platform stops the workflow modules one after another. Each of them closes its own
 * workers. The adapter waits only after the last module of an adapter instance, for the
 * workers of all modules together, within one shutdown grace. The test asserts that this is
 * ONE wait (the adapter says so once, naming all three modules), and that the whole close
 * stays within the shutdown budget of the runtime. It reports the numbers: what each module
 * waited for, and what the close of the application took.
 * <p>
 * The request timeout is the client's default. That is the case where a parked activation
 * request costs most, so the numbers are the ones an application gets without tuning.
 * <p>
 * The class is skipped when Docker is unavailable.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
@Testcontainers(disabledWithoutDocker = true)
public class Camunda8ShutdownOfThreeWorkflowModulesIT {

  private static final Duration ASK_EVERY = Duration.ofMillis(200);

  private static final Duration WAIT_AT_MOST = Duration.ofSeconds(60);

  private static final String ADAPTER_ID = "c8";

  private static final String REPORT_NAME = "what-three-workflow-modules-pay-for-a-shutdown";

  private static final List<String> WORKFLOW_MODULES = List.of("shutdown-one", "shutdown-two", "shutdown-three");

  /**
   * How long the workers are left alone before the application is closed. A worker sends its
   * next activation request right after the last one came back. Within this time every
   * worker of every module has one parked at the cluster, which is what a shutdown meets in
   * an application which runs for a while.
   */
  private static final Duration LET_THE_REQUESTS_PARK = Duration.ofSeconds(3);

  @Container
  static final GenericContainer<?> CAMUNDA = ClusterUnderTest.cluster();

  @Test
  @DisplayName("Three workflow modules drain as one wait within the shutdown budget")
  public void threeWorkflowModulesDrainAsOneWait(
      final TestReporter reporter) throws Exception {

    final var application = new SpringApplicationBuilder(ShutdownTestApplication.class)
        .run(
            "--spring.config.name=camunda8-shutdown-it",
            "--spring.main.web-application-type=none",
            "--vanillabp.adapters."
                + ADAPTER_ID
                + ".rest-address="
                + ClusterUnderTest.restAddress(CAMUNDA),
            "--vanillabp.adapters."
                + ADAPTER_ID
                + ".grpc-address="
                + ClusterUnderTest.grpcAddress(CAMUNDA));
    final var deploymentLog = appenderOn(Camunda8DeploymentService.class);
    final var drainLog = appenderOn(Camunda8Drain.class);
    final long closedIn;
    try {

      everyModuleServesAWorkflow(application);
      Thread.sleep(LET_THE_REQUESTS_PARK.toMillis());

      final var startedAt = System.nanoTime();
      application.close();
      closedIn = (System.nanoTime() - startedAt) / 1_000_000;

    } finally {
      if (application.isActive()) {
        application.close();
      }
      detach(Camunda8DeploymentService.class, deploymentLog);
      detach(Camunda8Drain.class, drainLog);
    }

    final var waitedPerModule = waitedPerModule(drainLog.list);
    final var grace = Camunda8AdapterConfiguration.DEFAULT_SHUTDOWN_GRACE;
    report(
        reporter,
        "three workflow modules, request timeout of the client's default, grace %s: each module waited %s, the whole close() took %d ms (budget %s), cluster %s, %d processors"
            .formatted(
                grace,
                waitedPerModule,
                Long.valueOf(closedIn),
                Camunda8AdapterConfiguration.PLATFORM_SHUTDOWN_BUDGET,
                ClusterUnderTest.image(),
                Integer.valueOf(Runtime.getRuntime().availableProcessors())));

    // ONE wait: the adapter waits once, after the last module, for the workers of all three
    assertEquals(1, oneWaitForAll(deploymentLog.list, WORKFLOW_MODULES.size()),
        "the adapter waits ONCE, for the workers of all three workflow modules together");
    assertEquals(WORKFLOW_MODULES, waitedPerModule.keySet().stream().sorted(this::inModuleOrder).toList(),
        "each workflow module says what its wait ended with: "
            + waitedPerModule);
    // the whole close, and not only the wait, has to fit into what the runtime grants
    assertTrue(
        closedIn < Camunda8AdapterConfiguration.PLATFORM_SHUTDOWN_BUDGET.toMillis(),
        "An application with three workflow modules is supposed to shut down within the "
            + Camunda8AdapterConfiguration.PLATFORM_SHUTDOWN_BUDGET
            + " its runtime grants it. This one took "
            + closedIn
            + " ms, and the modules waited "
            + waitedPerModule);

  }

  /**
   * Starts one workflow in each module and waits until each one ended. So each module is
   * shown to have workers of its own at the cluster, and none of them has work left when the
   * application closes.
   */
  private static void everyModuleServesAWorkflow(
      final ConfigurableApplicationContext application) throws Exception {

    final var transactions = application.getBean(TransactionTemplate.class);
    transactions.executeWithoutResult(status -> {
      application.getBean(ShutdownOneWorkflowService.class).startWorkflow("one");
      application.getBean(ShutdownTwoWorkflowService.class).startWorkflow("two");
      application.getBean(ShutdownThreeWorkflowService.class).startWorkflow("three");
    });

    awaitTheEnd("shutdown-one", () -> transactions
        .execute(status -> application
            .getBean(ShutdownOneAggregateRepository.class)
            .findById("one")
            .map(aggregate -> aggregate.getStepsDone() + aggregate.getEndedAs())
            .orElse(null)));
    awaitTheEnd("shutdown-two", () -> transactions
        .execute(status -> application
            .getBean(ShutdownTwoAggregateRepository.class)
            .findById("two")
            .map(aggregate -> aggregate.getStepsDone() + aggregate.getEndedAs())
            .orElse(null)));
    awaitTheEnd("shutdown-three", () -> transactions
        .execute(status -> application
            .getBean(ShutdownThreeAggregateRepository.class)
            .findById("three")
            .map(aggregate -> aggregate.getStepsDone() + aggregate.getEndedAs())
            .orElse(null)));

  }

  private static void awaitTheEnd(
      final String workflowModuleId,
      final Supplier<String> whatTheAggregateHolds) throws Exception {

    Await.until(
        () -> "first;second;COMPLETED".equals(whatTheAggregateHolds.get()),
        WAIT_AT_MOST, ASK_EVERY,
        "the workflow of module '"
            + workflowModuleId
            + "' to run both tasks and end");

  }

  /**
   * How many times the adapter said that it waits for the workers of that many workflow
   * modules together. The line is told by its arguments: the adapter, the number of modules,
   * the key of the grace and the grace itself.
   */
  private static long oneWaitForAll(
      final List<ILoggingEvent> events,
      final int modules) {

    final var graceKey = Camunda8AdapterConfiguration.propertyKey(ADAPTER_ID, "shutdown-grace");
    return events
        .stream()
        .filter(event -> event.getLevel() == Level.DEBUG)
        .map(ILoggingEvent::getArgumentArray)
        .filter(arguments -> (arguments != null) && (arguments.length == 4))
        .filter(arguments -> ADAPTER_ID.equals(arguments[0]))
        .filter(arguments -> Integer.valueOf(modules).equals(arguments[1]))
        .filter(arguments -> graceKey.equals(arguments[2]))
        .count();

  }

  /**
   * What the wait of each workflow module ended with, in milliseconds, as the drain of that
   * module reported it. Its report names the adapter, the module and the milliseconds, in
   * this order, whether the module drained or gave up.
   */
  private static Map<String, Object> waitedPerModule(
      final List<ILoggingEvent> events) {

    final var waited = new LinkedHashMap<String, Object>();
    events
        .stream()
        .map(ILoggingEvent::getArgumentArray)
        .filter(arguments -> (arguments != null) && (arguments.length >= 4))
        .filter(arguments -> ADAPTER_ID.equals(arguments[0]))
        .filter(arguments -> WORKFLOW_MODULES.contains(arguments[1]))
        .filter(arguments -> arguments[2] instanceof Number)
        .forEach(arguments -> waited.put((String) arguments[1], arguments[2]));
    return waited;

  }

  /**
   * Publishes the numbers to the test report and writes them to
   * <code>target/{@value #REPORT_NAME}.txt</code>. The report of Failsafe leaves an entry of
   * the test reporter out, so the file is what a reader of a build finds.
   */
  private static void report(
      final TestReporter reporter,
      final String measured) {

    reporter.publishEntry(REPORT_NAME, measured);
    try {
      Files.writeString(Path.of("target", REPORT_NAME
          + ".txt"), measured + System.lineSeparator());
    } catch (final IOException e) {
      throw new UncheckedIOException("Cannot write down what was measured", e);
    }

  }

  private int inModuleOrder(
      final String left,
      final String right) {

    return Integer.compare(WORKFLOW_MODULES.indexOf(left), WORKFLOW_MODULES.indexOf(right));

  }

  private static ListAppender<ILoggingEvent> appenderOn(
      final Class<?> loggingClass) {

    final var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    // a shutdown is normal work, so its lines are at DEBUG
    final var logger = (Logger) LoggerFactory.getLogger(loggingClass);
    logger.setLevel(Level.DEBUG);
    logger.addAppender(appender);
    return appender;

  }

  private static void detach(
      final Class<?> loggingClass,
      final ListAppender<ILoggingEvent> appender) {

    final var logger = (Logger) LoggerFactory.getLogger(loggingClass);
    logger.detachAppender(appender);
    logger.setLevel(null);
    appender.stop();

  }

}
