package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.client.api.worker.JobWorker;
import io.camunda.client.api.worker.JobWorkerBuilderStep1.JobWorkerBuilderStep3;
import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration.JobLease;
import io.vanillabp.camunda8.observability.Camunda8Metrics;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What a worker gets from the levels of the configuration, and what the start says about values
 * which cannot work.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8WorkerSettingsTest {

  private static final String TASK = Camunda8WorkerKeys.sectionOfATask("m", "Process", "slow", "c8");

  private static final String WORKFLOW = Camunda8WorkerKeys.sectionOfAWorkflow("m", "Process", "c8");

  private final List<String> warnings = new LinkedList<>();

  private final List<String> infos = new LinkedList<>();

  private static Camunda8WorkerKeys everything(
      final Camunda8WorkerKeys.Level level,
      final String section) {

    return new Camunda8WorkerKeys(
        level, section, 1, Duration.ofMillis(200), Duration.ofSeconds(30), true, Duration.ofHours(1), Duration
            .ofMinutes(5), JobLease.USE, "slow-worker");

  }

  private static Camunda8WorkerKeys onlyTheStream(
      final Duration timeout,
      final Duration inactivityTimeout) {

    return new Camunda8WorkerKeys(
        Camunda8WorkerKeys.Level.WORKFLOW, WORKFLOW, null, null, null, null, timeout, inactivityTimeout, null, " ");

  }

  private static Camunda8WorkerKeys onlyTheRequestTimeout(
      final Duration requestTimeout) {

    return new Camunda8WorkerKeys(
        Camunda8WorkerKeys.Level.TASK, TASK, null, null, requestTimeout, null, null, null, null, null);

  }

  private static Camunda8WorkerKeys onlyTheJobs(
      final int maxJobsActive) {

    return new Camunda8WorkerKeys(
        Camunda8WorkerKeys.Level.TASK, TASK, maxJobsActive, null, null, null, null, null, null, null);

  }

  private void validate(
      final Camunda8AdapterConfiguration configuration) {

    configuration.validateWorkerKeysBelowTheAdapter("c8", warnings::add, infos::add);

  }

  @Test
  @DisplayName("Each setting takes the most specific level which says something about it")
  public void eachSettingIsResolvedOnItsOwn() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setMaxJobsActive(16);
    configuration.setPollInterval(Duration.ofSeconds(1));
    configuration.setName("everybody");

    final var settings = Camunda8WorkerSettings.resolve(List.of(
        onlyTheJobs(1), onlyTheStream(Duration.ofHours(1), null), configuration.workerKeys("c8")));

    assertEquals(
        Optional.of(new Camunda8WorkerSettings.Value<>(1, Camunda8WorkerKeys.Level.TASK, TASK
            + ".max-jobs-active")),
        settings.maxJobsActive());
    assertEquals(WORKFLOW
        + ".stream-timeout", settings.streamTimeout().orElseThrow().key());
    assertEquals("vanillabp.adapters.c8.poll-interval", settings.pollInterval().orElseThrow().key());
    assertFalse(settings.pollInterval().orElseThrow().belowTheAdapter());
    assertEquals("everybody", settings.name().orElseThrow().value(), "a blank name says nothing");
    assertTrue(settings.requestTimeout().isEmpty());

  }

  @Test
  @DisplayName("A value set for one task reaches the worker of that task")
  public void aValueBelowTheAdapterIsSetOnTheWorker() {

    final var builder = mock(JobWorkerBuilderStep3.class, RETURNS_SELF);

    Camunda8Workers.applyWorkerOptions(
        builder, "c8", "slow", Camunda8WorkerSettings
            .resolve(List.of(everything(Camunda8WorkerKeys.Level.TASK, TASK))),
        Camunda8Metrics.NONE);

    verify(builder).maxJobsActive(1);
    verify(builder).pollInterval(Duration.ofMillis(200));
    verify(builder).requestTimeout(Duration.ofSeconds(30));
    verify(builder).streamEnabled(true);
    verify(builder).streamTimeout(Duration.ofHours(1));
    verify(builder).name("slow-worker");

  }

  @Test
  @DisplayName("A value of the adapter level stays on the client, so an environment variable still wins over it")
  public void aValueOfTheAdapterIsLeftToTheClient() {

    final var builder = mock(JobWorkerBuilderStep3.class, RETURNS_SELF);

    Camunda8Workers.applyWorkerOptions(
        builder, "c8", "slow", Camunda8WorkerSettings
            .resolve(List.of(everything(Camunda8WorkerKeys.Level.ADAPTER, "vanillabp.adapters.c8"))),
        Camunda8Metrics.NONE);

    verify(builder, never()).maxJobsActive(anyInt());
    verify(builder, never()).pollInterval(any());
    verify(builder, never()).requestTimeout(any());
    verify(builder, never()).streamEnabled(anyBoolean());
    // the client has no default for these
    verify(builder).streamTimeout(Duration.ofHours(1));
    verify(builder).name("slow-worker");

  }

  @Test
  @DisplayName("A worker without a configured name carries the worker id of its instance")
  public void theWorkerIdIsTheNameWhereNothingIsConfigured() {

    final var builder = mock(JobWorkerBuilderStep3.class, RETURNS_SELF);
    final var before = System.getProperty(Camunda8WorkerId.WORKER_ID_PROPERTY);
    System.setProperty(Camunda8WorkerId.WORKER_ID_PROPERTY, "pod-7");
    try {
      Camunda8Workers.applyWorkerOptions(
          builder, "c8", "slow", new Camunda8AdapterConfiguration(), Camunda8Metrics.NONE);
    } finally {
      if (before == null) {
        System.clearProperty(Camunda8WorkerId.WORKER_ID_PROPERTY);
      } else {
        System.setProperty(Camunda8WorkerId.WORKER_ID_PROPERTY, before);
      }
    }

    verify(builder).name("pod-7");

  }

  @Test
  @DisplayName("The worker id is looked for in the order of version 1")
  public void theWorkerIdIsReadAsVersionOneDid() {

    final var environment = Map.of("WORKER_ID", "from-the-environment");
    final var both = Map.of("WORKER_ID", "first-property", "workerId", "second-property");

    assertEquals(Optional.of("from-the-environment"), Camunda8WorkerId.find(environment::get, both::get));
    assertEquals(Optional.of("first-property"), Camunda8WorkerId.find(name -> " ", both::get));
    assertEquals(
        Optional.of("second-property"), Camunda8WorkerId
            .find(name -> null, Map.of("workerId", "second-property")::get));
    assertEquals(Optional.empty(), Camunda8WorkerId.find(name -> null, name -> null));

  }

  @Test
  @DisplayName("Two elements with different values cannot share one worker, and both places are named")
  public void differencesNameBothPlaces() {

    final var one = Camunda8WorkerSettings.resolve(List.of(everything(Camunda8WorkerKeys.Level.TASK, TASK)));
    final var nothing = Camunda8WorkerSettings.resolve(List.of());

    assertEquals(List.of(), one.differencesTo(one));
    final var differences = one.differencesTo(nothing);
    assertEquals(8, differences.size(), differences::toString);
    assertTrue(differences.getFirst().contains("1 from '%s.max-jobs-active'".formatted(TASK)), differences::toString);
    assertTrue(differences.getFirst().contains("not set at any level"), differences::toString);
    assertTrue(differences.toString().contains("use from '%s.job-lease'".formatted(TASK)), differences::toString);

  }

  @Test
  @DisplayName("An inactivity timeout which is not shorter than the stream timeout ends the start")
  public void anInactivityTimeoutWhichNeverFiresEndsTheStart() {

    final var tooLong = Camunda8WorkerSettings
        .resolve(List.of(onlyTheStream(Duration.ofMinutes(5), Duration.ofMinutes(5))));
    final var refusal = assertThrows(
        IllegalStateException.class, () -> tooLong.refuseAnInactivityTimeoutWhichNeverFires("slow"));
    assertTrue(refusal.getMessage().contains(WORKFLOW
        + ".stream-inactivity-timeout: PT5M"), refusal.getMessage());
    assertTrue(refusal.getMessage().contains(WORKFLOW
        + ".stream-timeout: PT5M"), refusal.getMessage());

    final var longerThanTheDefault = Camunda8WorkerSettings
        .resolve(List.of(onlyTheStream(null, Duration.ofHours(9))));
    assertTrue(
        assertThrows(
            IllegalStateException.class,
            () -> longerThanTheDefault.refuseAnInactivityTimeoutWhichNeverFires("slow"))
            .getMessage()
            .contains("the client's default of PT8H"));

    // these two are fine
    Camunda8WorkerSettings
        .resolve(List.of(onlyTheStream(null, Duration.ofMinutes(5))))
        .refuseAnInactivityTimeoutWhichNeverFires("slow");
    Camunda8WorkerSettings
        .resolve(List.of(onlyTheStream(Duration.ofMinutes(5), null)))
        .refuseAnInactivityTimeoutWhichNeverFires("slow");

  }

  @Test
  @DisplayName("One job for one task is fine, although it is below the number of execution slots")
  public void aTaskMayTakeOneJobAtATime() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.provideWorkerKeysBelowTheAdapter(List.of(onlyTheJobs(1)));

    configuration.validateWorkerConfiguration("c8");
    validate(configuration);

    assertEquals(List.of(), warnings);

  }

  @Test
  @DisplayName("A worker which may hold no job ends the start")
  public void aWorkerWithoutAnyJobEndsTheStart() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.provideWorkerKeysBelowTheAdapter(List.of(onlyTheJobs(0)));

    final var refusal = assertThrows(IllegalStateException.class, () -> validate(configuration));

    assertTrue(refusal.getMessage().contains(TASK
        + ".max-jobs-active: 0"), refusal.getMessage());

  }

  @Test
  @DisplayName("A request timeout below one second is warned about at every level")
  public void aShortRequestTimeoutIsWarnedAboutBelowTheAdapter() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.provideWorkerKeysBelowTheAdapter(List.of(onlyTheRequestTimeout(Duration.ofMillis(500))));

    validate(configuration);

    assertEquals(1, warnings.size(), warnings::toString);
    assertTrue(warnings.getFirst().contains(TASK
        + ".request-timeout: PT0.5S"), warnings.getFirst());

  }

  @Test
  @DisplayName("The check of the shutdown grace takes the longest request timeout of all levels")
  public void theGraceIsHeldAgainstTheLongestRequestTimeout() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.provideWorkerKeysBelowTheAdapter(List.of(
        onlyTheRequestTimeout(Duration.ofSeconds(5)), onlyTheRequestTimeout(Duration.ofSeconds(25))));

    configuration.validateShutdownGrace("c8", warnings::add);

    assertEquals(1, warnings.size(), warnings::toString);
    assertTrue(warnings.getFirst().contains(TASK
        + ".request-timeout: PT25S"), warnings.getFirst());

  }

  @Test
  @DisplayName("The open workers say which request timeout is the longest one")
  public void theLongestRequestTimeoutOfTheOpenWorkers() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.setRestAddress("http://localhost:65535");
    try (var factory = new Camunda8ClientFactory("c8", configuration)) {
      final var client = Duration.ofSeconds(10);
      assertEquals(client, factory.longestRequestTimeoutOfTheOpenWorkers(client));

      final var slow = open(factory, Duration.ofSeconds(30));
      assertEquals(Duration.ofSeconds(30), factory.longestRequestTimeoutOfTheOpenWorkers(client));
      open(factory, Duration.ofSeconds(2));
      when(slow.isClosed()).thenReturn(true);
      assertEquals(Duration.ofSeconds(2), factory.longestRequestTimeoutOfTheOpenWorkers(client));
      // a worker without a timeout of its own waits as long as the client does
      open(factory, null);
      assertEquals(client, factory.longestRequestTimeoutOfTheOpenWorkers(client));
      assertEquals(
          Camunda8WorkerSettings.ofTheAdapter("c8", configuration), factory
              .getWorkerSettingsResolver()
              .workerSettingsFor("m", "Process", "slow"));
    }

  }

  private static JobWorker open(
      final Camunda8ClientFactory factory,
      final Duration requestTimeout) {

    final var worker = mock(JobWorker.class);
    final var builder = mock(JobWorkerBuilderStep3.class);
    when(builder.open()).thenReturn(worker);
    return requestTimeout == null
        ? Camunda8Workers.open(builder, factory)
        : Camunda8Workers.open(
            builder, factory, Camunda8WorkerSettings.resolve(List.of(onlyTheRequestTimeout(requestTimeout))));

  }

  @Test
  @DisplayName("What this release line cannot do is applied or named, and never refused")
  public void whatTheLineCannotDoIsNamed() {

    final var configuration = new Camunda8AdapterConfiguration();
    configuration.provideWorkerKeysBelowTheAdapter(List.of(everything(Camunda8WorkerKeys.Level.TASK, TASK)));

    validate(configuration);

    final var expected = (Camunda8StreamInactivity.supportedByThisLine() ? 0 : 1) + (Camunda8JobLease
        .supportedByThisLine() ? 0 : 1);
    assertEquals(expected, infos.size(), infos::toString);
    assertTrue(infos.stream().allMatch(info -> info.contains(TASK)), infos::toString);
    assertEquals(
        Camunda8JobLease.supportedByThisLine()
            ? Optional.of(TASK
                + ".job-lease")
            : Optional.empty(),
        configuration.keyWhichLeases("c8"));

  }

  @Test
  @DisplayName("An environment variable changes the default of the client, not a value set on one worker")
  public void aValueOfTheWorkerWinsOverTheEnvironment() throws Exception {

    // the client puts CAMUNDA_CLIENT_WORKER_STREAM_ENABLED over the default its builder got. The
    // worker builder starts with that default and reads no environment itself
    final var environment = io.camunda.client.impl.util.Environment.system();
    environment.put("CAMUNDA_CLIENT_WORKER_STREAM_ENABLED", "true");
    try (var client = io.camunda.client.CamundaClient
        .newClientBuilder()
        .restAddress(java.net.URI.create("http://localhost:65535"))
        .defaultJobWorkerStreamEnabled(false)
        .build()) {
      final var builder = client
          .newWorker()
          .jobType("slow")
          .handler((
              jobClient,
              job) -> {
          });
      final var streaming = builder.getClass().getDeclaredField("enableStreaming");
      streaming.setAccessible(true);
      assertEquals(true, streaming.get(builder), "the variable won over the default");

      builder.streamEnabled(false);

      assertEquals(false, streaming.get(builder), "the value of the worker won over the variable");
    } finally {
      environment.remove("CAMUNDA_CLIENT_WORKER_STREAM_ENABLED");
    }

  }

}
