package io.vanillabp.camunda8.loadtest;

import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionTemplate;

import com.zaxxer.hikari.HikariDataSource;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.vanillabp.bpmsdouble.DummyDeploymentService;
import io.vanillabp.loadharness.ConnectionPoolProbe;
import io.vanillabp.loadharness.LoadAggregate;
import io.vanillabp.loadharness.LoadAggregates;
import io.vanillabp.loadharness.LoadApplication;
import io.vanillabp.loadharness.LoadDriver;
import io.vanillabp.loadharness.RoundSettings;
import io.vanillabp.spi.process.ProcessService;

/**
 * The application of the load run. It starts against a Camunda 8 cluster, runs one round
 * when <code>load.output</code> is set, writes the numbers and ends. The round, the work and
 * the numbers are those of the platform's load run. Only the BPMS under it is a real one.
 * <p>
 * Started with <code>record</code> as its first argument, it starts no Spring context and
 * writes the row of a finished run instead, see {@link RecordTheRun}.
 */
@SpringBootApplication
public class LoadTestApplication {

  /**
   * The workflow module of the load process, as <code>application.yaml</code> names it.
   */
  static final String WORKFLOW_MODULE_ID = "load";

  /**
   * Starts the application, runs a round and ends. Or writes the row of a run, see the
   * class comment.
   *
   * @param args The command line
   * @throws IOException If the numbers cannot be written
   */
  public static void main(
      final String[] args) throws IOException {

    if ((args.length > 0) && RecordTheRun.COMMAND.equals(args[0])) {
      System.exit(RecordTheRun.run(Arrays.copyOfRange(args, 1, args.length)));
    }
    final var context = SpringApplication.run(LoadTestApplication.class, args);
    runRound(context);
    System.exit(SpringApplication.exit(context));

  }

  /**
   * Runs the round of a started application. It runs after the start and not inside it,
   * because VanillaBP dispatches its outbox only once the application is ready.
   *
   * @param context The started application
   * @return Whether a round ran, which it does only where <code>load.output</code> is set
   * @throws IOException If the numbers cannot be written
   */
  static boolean runRound(
      final ConfigurableApplicationContext context) throws IOException {

    final var environment = context.getEnvironment();
    final var settings = RoundSettings.from(key -> Optional.ofNullable(environment.getProperty(key)));
    // The double of the platform runs whatever number of service tasks it is told. The
    // cluster runs the model, and the model holds a fixed number of them.
    if (settings.work().serviceTasks() != LoadWorkflowService.SERVICE_TASKS) {
      throw new IllegalArgumentException(
          "load.service-tasks is %d, but LoadProcess.bpmn of this application holds %d service tasks"
              .formatted(settings.work().serviceTasks(), LoadWorkflowService.SERVICE_TASKS));
    }
    return settings.runAndWrite(context.getBean(LoadApplication.class), context.getBean(LoadDriver.class));

  }

  @Bean
  LoadAggregates loadAggregates() {

    return new LoadAggregates();

  }

  @Bean
  ClusterLoadDriver loadDriver(
      final LoadAggregates aggregates) {

    return new ClusterLoadDriver(aggregates);

  }

  @Bean
  SimpleMeterRegistry loadMeterRegistry() {

    return new SimpleMeterRegistry();

  }

  @Bean
  LoadApplication loadApplication(
      final TransactionTemplate transactions,
      final ProcessService<LoadAggregate> processService,
      final MeterRegistry meters,
      final ObjectProvider<MeterBinder> binders,
      final DataSource dataSource) {

    // without the Actuator nobody hands the meter binders of VanillaBP a registry, so the
    // application does it here
    binders.orderedStream().forEach(binder -> binder.bindTo(meters));

    final ConnectionPoolProbe pool = dataSource instanceof HikariDataSource hikari
        ? new ConnectionPoolProbe() {

          @Override
          public int active() {

            final var bean = hikari.getHikariPoolMXBean();
            return bean == null
                ? 0
                : bean.getActiveConnections();

          }

          @Override
          public int pending() {

            final var bean = hikari.getHikariPoolMXBean();
            return bean == null
                ? 0
                : bean.getThreadsAwaitingConnection();

          }

        }
        : ConnectionPoolProbe.NONE;
    return new LoadApplication() {

      @Override
      public <T> T inTransaction(
          final Supplier<T> work) {

        return transactions.execute(status -> work.get());

      }

      @Override
      public ProcessService<LoadAggregate> processService() {

        return processService;

      }

      /**
       * There is no double here. Only the driver of the platform asks for it, to play the
       * BPMS, and {@link ClusterLoadDriver} lets the cluster do that instead.
       */
      @Override
      public DummyDeploymentService bpms() {

        throw new UnsupportedOperationException("the cluster plays the BPMS in this run, there is no double");

      }

      @Override
      public String workflowModuleId() {

        return WORKFLOW_MODULE_ID;

      }

      @Override
      public MeterRegistry meters() {

        return meters;

      }

      @Override
      public ConnectionPoolProbe connectionPool() {

        return pool;

      }

    };

  }

}
