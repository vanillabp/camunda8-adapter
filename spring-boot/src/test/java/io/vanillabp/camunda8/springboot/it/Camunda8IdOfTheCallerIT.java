package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.camunda8.wiring.Camunda8IdOfTheCaller;
import io.vanillabp.camunda8.wiring.Camunda8IdOfTheCaller.CalledProcess;
import io.vanillabp.integration.adapter.spi.workflowstart.CallingWorkflow;
import io.vanillabp.integration.test.utils.Await;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What a cluster makes of the mappings with which the adapter keeps the ids of a calling and of
 * a called workflow apart. The adapter writes them into hand-written models, and the bare client
 * runs the models. So nothing but the mappings and the cluster decides.
 * <p>
 * The ids are numbers, and the caller has 5. Every called process here either never writes the
 * variable, writes the same value again, or writes 900. The first two matter: the cluster hands an
 * unchanged variable past the copy which a mapping made. The last test of this class shows what
 * that does to <code>null</code>, which looks like the simpler mapping.
 */
@ExtendWith(SuppressOutputExtension.class)
@SuppressOutputExtension.SuppressBackgroundOutput
public class Camunda8IdOfTheCallerIT extends TestOnTheSharedCluster {

  private static final String MODULE = "shop";

  private static final Duration ANSWER_WITHIN = Duration.ofSeconds(60);

  private static final Duration ASK_EVERY = Duration.ofMillis(100);

  private static final String BY_NAME = "processId=\"%s\"";

  private static final String BY_EXPRESSION = "processId=\"=whichProcess\"";

  private static final String ONE_PER_ITEM = """
      <bpmn:multiInstanceLoopCharacteristics>
        <bpmn:extensionElements><zeebe:loopCharacteristics inputCollection="=[1, 2]" inputElement="item" /></bpmn:extensionElements>
      </bpmn:multiInstanceLoopCharacteristics>
      """;

  /**
   * What the called process does with the variable of the id.
   */
  enum TheCalledProcess {
    NEVER_WRITES_IT,
    WRITES_THE_SAME,
    WRITES_ITS_OWN
  }

  @ParameterizedTest
  @EnumSource
  @DisplayName("A called process gets the name of its caller, and the caller keeps its id")
  public void aCallByName(
      final TheCalledProcess calledProcess) {

    assertTheIdsStayApart("CallerByName", BY_NAME, "", "", 1, calledProcess);

  }

  @ParameterizedTest
  @EnumSource
  @DisplayName("The same holds where the process is named by an expression")
  public void aCallByExpression(
      final TheCalledProcess calledProcess) {

    assertTheIdsStayApart("CallerByExpression", BY_EXPRESSION, "", "", 1, calledProcess);

  }

  @ParameterizedTest
  @EnumSource
  @DisplayName("The same holds for a multi-instance call activity")
  public void aCallPerItem(
      final TheCalledProcess calledProcess) {

    assertTheIdsStayApart("CallerPerItem", BY_NAME, "", ONE_PER_ITEM, 2, calledProcess);

  }

  @ParameterizedTest
  @EnumSource
  @DisplayName("The same holds where the model keeps the variables of the caller to itself")
  public void aCallWhichHandsNothingDown(
      final TheCalledProcess calledProcess) {

    assertTheIdsStayApart(
        "CallerToItself", BY_NAME
            + " propagateAllParentVariables=\"false\"",
        "", "", 1, calledProcess);

  }

  @Test
  @DisplayName("An id the application prepared for the called workflow arrives, and no caller is named")
  public void anIdTheApplicationPrepared() {

    try (final var client = client()) {
      final var modelled = "<zeebe:input source=\"=prepared\" target=\"id\" />";
      deployCalled(client, "CalledWithAPreparedId");
      deploy(client, protectedBy(caller("CallerWithAPreparedId",
          BY_NAME.formatted("CalledWithAPreparedId")
              + " propagateAllChildVariables=\"false\"",
          modelled, "")));
      start(client, "CallerWithAPreparedId", "CalledWithAPreparedId");

      final var called = jobOf(client, "CalledWithAPreparedId");
      assertEquals(77, called.getVariablesAsMap().get("id"));
      assertNull(callerNamedIn(called));
      complete(client, called, Map.of());

      assertEquals(5, jobOf(client, "CallerWithAPreparedId").getVariablesAsMap().get("id"));
    }

  }

  @Test
  @DisplayName("A process called by a called workflow is told its direct caller, not the one further up")
  public void theDirectCallerIsNamed() {

    // First calls Second, which has an aggregate of its own, and Second calls Third, which works on
    // the aggregate of Second and reports its start as well. First and Second both have the id 5
    try (final var client = client()) {
      deployCalled(client, "TheThird");
      deploy(client, deployed(
          caller("TheSecond", BY_NAME.formatted("TheThird"), "", ""), CalledProcess.ON_THE_SAME_AGGREGATE));
      deploy(client, protectedBy(caller("TheFirst", BY_NAME.formatted("TheSecond"), "", "")));
      start(client, "TheFirst", "TheSecond");

      final var third = jobOf(client, "TheThird");
      assertEquals(5, third.getVariablesAsMap().get("id"));
      assertEquals(new CallingWorkflow(MODULE, "TheSecond", "5"), callerNamedIn(third));
    }

  }

  @Test
  @DisplayName("Where a called workflow names the next one itself, the caller further up is not named either")
  public void aPreparedIdFurtherDown() {

    // the id which TheMiddle prepared is the same number as the id of TheTop
    try (final var client = client()) {
      deployCalled(client, "TheBottom");
      deploy(client, protectedBy(caller("TheMiddle", BY_NAME.formatted("TheBottom"),
          "<zeebe:input source=\"=5\" target=\"id\" />", "")));
      deploy(client, protectedBy(caller("TheTop", BY_NAME.formatted("TheMiddle"), "", "")));
      start(client, "TheTop", "TheMiddle");

      final var bottom = jobOf(client, "TheBottom");
      assertEquals(5, bottom.getVariablesAsMap().get("id"));
      assertNull(callerNamedIn(bottom), "the 5 names the called workflow and is not inherited");
    }

  }

  @Test
  @DisplayName("Through a process nobody serves here, the caller in front of it is named, together with its id")
  public void aForeignProcessInBetween() {

    try (final var client = client()) {
      deployCalled(client, "BehindTheForeignOne");
      deploy(client, protectedBy(caller("InFrontOfTheForeignOne", BY_EXPRESSION, "", "")));

      // it passes on what it got. The id is the one of the caller which is named
      deploy(client, caller("ForeignPassingOn", BY_NAME.formatted("BehindTheForeignOne"), "", ""));
      start(client, "InFrontOfTheForeignOne", "ForeignPassingOn");
      final var passedOn = jobOf(client, "BehindTheForeignOne");
      assertEquals(5, passedOn.getVariablesAsMap().get("id"));
      assertEquals(new CallingWorkflow(MODULE, "InFrontOfTheForeignOne", "5"), callerNamedIn(passedOn));
      complete(client, passedOn, Map.of());

      // it hands over an id of its own. That differs from the id of the named caller, so the
      // platform reads it as the name of the called workflow
      deploy(client, caller("ForeignNaming", BY_NAME.formatted("BehindTheForeignOne"),
          "<zeebe:input source=\"=7\" target=\"id\" />", ""));
      start(client, "InFrontOfTheForeignOne", "ForeignNaming");
      final var named = jobOf(client, "BehindTheForeignOne");
      assertEquals(7, named.getVariablesAsMap().get("id"));
      assertEquals(new CallingWorkflow(MODULE, "InFrontOfTheForeignOne", "5"), callerNamedIn(named));
    }

  }

  @Test
  @DisplayName("What comes back up names nobody wrongly, also for a caller which was called itself")
  public void whatComesBackUp() {

    try (final var client = client()) {
      deployCalled(client, "TheLeaf");
      deploy(client, protectedBy(caller("TheInner", BY_NAME.formatted("TheLeaf"), "", "")));
      // calls TheInner first and then, from the same scope, another process
      deployCalled(client, "TheNextLeaf");
      deploy(client, protectedBy(model("TheOuter", """
          <bpmn:callActivity id="First">
            <bpmn:extensionElements><zeebe:calledElement processId="TheInner" /></bpmn:extensionElements>
          </bpmn:callActivity>
          <bpmn:sequenceFlow id="ToTheSecond" sourceRef="First" targetRef="Last" />
          <bpmn:callActivity id="Last">
            <bpmn:extensionElements><zeebe:calledElement processId="TheNextLeaf" /></bpmn:extensionElements>
          </bpmn:callActivity>
          """)));
      start(client, "TheOuter", "TheInner");

      final var leaf = jobOf(client, "TheLeaf");
      assertEquals(new CallingWorkflow(MODULE, "TheInner", "5"), callerNamedIn(leaf));
      complete(client, leaf, Map.of());

      // the variable came back past the call activity. Now it names the workflow in whose scope
      // it stands. Nobody reads it there, because the start of that workflow is over
      final var afterTheCall = jobOf(client, "TheInner");
      assertEquals(new CallingWorkflow(MODULE, "TheInner", "5"), callerNamedIn(afterTheCall));
      complete(client, afterTheCall, Map.of("id", 900));

      // and the next call writes it again
      final var nextLeaf = jobOf(client, "TheNextLeaf");
      assertEquals(5, nextLeaf.getVariablesAsMap().get("id"));
      assertEquals(new CallingWorkflow(MODULE, "TheOuter", "5"), callerNamedIn(nextLeaf));
    }

  }

  /**
   * The places where a model can put another value under the name of the id variable, so that the
   * call activity no longer sees the id of its own workflow.
   */
  enum Shadow {
    ITEM_OF_THE_CALL_ACTIVITY(77),
    ITEM_OF_A_SUBPROCESS(77),
    INPUT_MAPPING_OF_A_SUBPROCESS(77),
    INPUT_MAPPING_OF_AN_AD_HOC_SUBPROCESS(77),
    // the cluster creates these two while the element starts, before there is anything in them
    OUTPUT_ELEMENT_OF_A_SUBPROCESS(null),
    OUTPUT_COLLECTION_OF_AN_AD_HOC_SUBPROCESS(List.of());

    private final Object value;

    Shadow(
        final Object value) {

      this.value = value;

    }

    String around(
        final String call) {

      final var mapping = "<zeebe:ioMapping><zeebe:input source=\"=77\" target=\"id\" /></zeebe:ioMapping>";
      return switch (this) {
        case ITEM_OF_THE_CALL_ACTIVITY -> call
            .replace("</bpmn:callActivity>", perItem("inputElement=\"id\"")
                + "</bpmn:callActivity>")
            .replace("id=\"TheCall\"", "id=\"First\"");
        case ITEM_OF_A_SUBPROCESS -> subprocess("", perItem("inputElement=\"id\""), call);
        case INPUT_MAPPING_OF_A_SUBPROCESS -> subprocess(mapping, "", call);
        case INPUT_MAPPING_OF_AN_AD_HOC_SUBPROCESS -> adHoc("", mapping, call);
        case OUTPUT_ELEMENT_OF_A_SUBPROCESS -> subprocess(
            "", perItem("inputElement=\"item\" outputElement=\"=id\" outputCollection=\"ids\""), call);
        case OUTPUT_COLLECTION_OF_AN_AD_HOC_SUBPROCESS ->
          adHoc("outputCollection=\"id\" outputElement=\"=1\"", "", call);
      };

    }

    private static String perItem(
        final String attributes) {

      return """
          <bpmn:multiInstanceLoopCharacteristics>
            <bpmn:extensionElements><zeebe:loopCharacteristics inputCollection="=[77]" %s /></bpmn:extensionElements>
          </bpmn:multiInstanceLoopCharacteristics>
          """.formatted(attributes);

    }

    private static String subprocess(
        final String extension,
        final String loop,
        final String call) {

      return """
          <bpmn:subProcess id="First">
            <bpmn:extensionElements>%s</bpmn:extensionElements>
            %s
            <bpmn:startEvent id="SubStart" />
            <bpmn:sequenceFlow id="ToTheCall" sourceRef="SubStart" targetRef="TheCall" />
            %s
            <bpmn:sequenceFlow id="ToTheSubEnd" sourceRef="TheCall" targetRef="SubEnd" />
            <bpmn:endEvent id="SubEnd" />
          </bpmn:subProcess>
          """.formatted(extension, loop, call);

    }

    private static String adHoc(
        final String attributes,
        final String extension,
        final String call) {

      return """
          <bpmn:adHocSubProcess id="First">
            <bpmn:extensionElements>
              <zeebe:adHoc activeElementsCollection="=[&#34;TheCall&#34;]" %s />
              %s
            </bpmn:extensionElements>
            %s
          </bpmn:adHocSubProcess>
          """.formatted(attributes, extension, call);

    }

  }

  @ParameterizedTest
  @EnumSource
  @DisplayName("Another value under the name of the id is the name of the called workflow, and nobody else is named")
  public void anotherValueUnderTheNameOfTheId(
      final Shadow shadow) {

    try (final var client = client()) {
      final var called = "CalledBehindShadow"
          + shadow.ordinal();
      final var caller = "CallerWithShadow"
          + shadow.ordinal();
      deployCalled(client, called);
      deploy(client,
          protectedBy(model(caller,
              shadow.around(
                  """
                      <bpmn:callActivity id="TheCall">
                        <bpmn:extensionElements><zeebe:calledElement processId="%s" propagateAllChildVariables="false" /></bpmn:extensionElements>
                      </bpmn:callActivity>
                      """
                      .formatted(called)) + """
                          <bpmn:sequenceFlow id="ToTheTask" sourceRef="First" targetRef="Last" />
                          """ + task("Last", caller))));
      start(client, caller, called);

      final var job = jobOf(client, called);
      assertEquals(shadow.value, job.getVariablesAsMap().get("id"));
      assertNull(callerNamedIn(job), "the value is not the id of the caller, so the platform must not ignore it");
      assertNull(
          job.getVariablesAsMap().get(Camunda8IdOfTheCaller.CALLER_VARIABLE), "and no other caller is passed on");
    }

  }

  @Test
  @DisplayName("The item which named the called workflow comes back over the id, unless the model keeps it out")
  public void theItemComesBack() {

    try (final var client = client()) {
      for (final var takesBack : List.of(true, false)) {
        final var called = "CalledByItem"
            + takesBack;
        final var caller = "CallerByItem"
            + takesBack;
        deployCalled(client, called);
        deploy(client,
            protectedBy(caller(caller,
                BY_NAME.formatted(called) + " propagateAllChildVariables=\"%s\"".formatted(takesBack), "", ONE_PER_ITEM
                    .replace("[1, 2]", "[77]")
                    .replace("\"item\"", "\"id\""))));
        start(client, caller, called);
        complete(client, jobOf(client, called), Map.of());

        assertEquals(
            takesBack ? 77 : 5, jobOf(client, caller).getVariablesAsMap().get("id"),
            "this is what the start warns about, and the way out it names");
      }
    }

  }

  @Test
  @DisplayName("The name of the id variable may be a word the adapter uses itself")
  public void anIdVariableWithTheNameOfAKey() {

    try (final var client = client()) {
      deployCalled(client, "CalledWithAnOddName");
      for (final var idVariable : List.of("module", "process", "variable")) {
        final var caller = "CallerWithAnOddName_"
            + idVariable;
        final var model = caller(caller, BY_NAME.formatted("CalledWithAnOddName"), "", "").clone();
        Camunda8IdOfTheCaller
            .protect(model, MODULE, caller, "First", idVariable, CalledProcess.ON_ANOTHER_AGGREGATE);
        deploy(client, model);
        client
            .newCreateInstanceCommand()
            .bpmnProcessId(caller)
            .latestVersion()
            .variables(Map.of(idVariable, 5))
            .send()
            .join();

        final var called = jobOf(client, "CalledWithAnOddName");
        assertEquals(
            new CallingWorkflow(MODULE, caller, "5"),
            Camunda8IdOfTheCaller.of(called.getVariablesAsMap(), () -> idVariable, (
                module,
                process) -> process));
        complete(client, called, Map.of(idVariable, 900));
        assertEquals(5, jobOf(client, caller).getVariablesAsMap().get(idVariable));
      }
    }

  }

  @Test
  @DisplayName("A workflow which runs on the old model keeps the old behaviour")
  public void aWorkflowOnTheOldModel() {

    try (final var client = client()) {
      deployCalled(client, "CalledByAnOldModel");
      final var model = caller("CallerOnAnOldModel", BY_NAME.formatted("CalledByAnOldModel"), "", "");
      deploy(client, model);
      start(client, "CallerOnAnOldModel", "CalledByAnOldModel");
      final var called = jobOf(client, "CalledByAnOldModel");
      // the application is updated while the workflow is inside the call
      deploy(client, protectedBy(model));

      assertNull(callerNamedIn(called));
      complete(client, called, Map.of("id", 900));
      assertEquals(
          900, jobOf(client, "CallerOnAnOldModel").getVariablesAsMap().get("id"),
          "a workflow stays on the version it was started with, so its id is still overwritten");
    }

  }

  @Test
  @DisplayName("Null instead of the copy would erase the id of the caller where the called process never writes it")
  public void whyTheCopyIsNotNull() {

    try (final var client = client()) {
      deployCalled(client, "CalledWithNull");
      deploy(client, caller("CallerWithNull", BY_NAME.formatted("CalledWithNull"),
          "<zeebe:input source=\"=null\" target=\"id\" />", ""));
      start(client, "CallerWithNull", "CalledWithNull");
      complete(client, jobOf(client, "CalledWithNull"), Map.of());

      assertNull(
          jobOf(client, "CallerWithNull").getVariablesAsMap().get("id"),
          "The cluster kept the id of the caller although the called process handed an unchanged null back. "
              + "That is news about Camunda, not a defect of this repository. Then the mapping could be null, and "
              + "the called process would never see the id of its caller.");
    }

  }

  private void assertTheIdsStayApart(
      final String name,
      final String calledElement,
      final String mappings,
      final String loop,
      final int calls,
      final TheCalledProcess calledProcess) {

    final var caller = name + calledProcess.ordinal();
    final var called = "CalledBy"
        + caller;
    try (final var client = client()) {
      deployCalled(client, called);
      deploy(client, protectedBy(caller(caller, calledElement.formatted(called), mappings, loop)));
      start(client, caller, called);

      final var jobs = new ArrayList<ActivatedJob>();
      for (var i = 0; i < calls; ++i) {
        jobs.add(jobOf(client, called));
      }
      for (final var job : jobs) {
        assertEquals(new CallingWorkflow(MODULE, caller, "5"), callerNamedIn(job));
        final var written = new HashMap<String, Object>(Map.of("result", "of-the-called-process"));
        switch (calledProcess) {
          case NEVER_WRITES_IT -> {
          }
          case WRITES_THE_SAME -> written.put("id", 5);
          case WRITES_ITS_OWN -> written.put("id", 900);
        }
        complete(client, job, written);
      }

      final var afterTheCall = jobOf(client, caller).getVariablesAsMap();
      assertEquals(5, afterTheCall.get("id"), "the caller keeps its id");
      assertEquals("of-the-called-process", afterTheCall.get("result"), "and still gets everything else");
    }

  }

  private static CallingWorkflow callerNamedIn(
      final ActivatedJob job) {

    return Camunda8IdOfTheCaller.of(job.getVariablesAsMap(), () -> "id", (
        module,
        process) -> process);

  }

  private static BpmnModelInstance protectedBy(
      final BpmnModelInstance model) {

    return deployed(model, CalledProcess.ON_ANOTHER_AGGREGATE);

  }

  /**
   * The model as the adapter deploys it.
   */
  private static BpmnModelInstance deployed(
      final BpmnModelInstance model,
      final CalledProcess calledProcess) {

    final var copy = model.clone();
    final var process = copy
        .getModelElementsByType(io.camunda.zeebe.model.bpmn.instance.Process.class)
        .iterator()
        .next()
        .getId();
    Camunda8IdOfTheCaller
        .callsOf(copy, process)
        .forEach(call -> Camunda8IdOfTheCaller.protect(copy, MODULE, process, call.id(), "id", calledProcess));
    return copy;

  }

  private static BpmnModelInstance caller(
      final String bpmnProcessId,
      final String calledElement,
      final String mappings,
      final String loop) {

    return model(bpmnProcessId, """
        <bpmn:callActivity id="First">
          <bpmn:extensionElements>
            <zeebe:calledElement %s />
            %s
          </bpmn:extensionElements>
          %s
        </bpmn:callActivity>
        <bpmn:sequenceFlow id="ToTheTask" sourceRef="First" targetRef="Last" />
        %s
        """.formatted(
        calledElement,
        mappings.isEmpty()
            ? ""
            : "<zeebe:ioMapping>%s</zeebe:ioMapping>".formatted(mappings),
        loop, task("Last", bpmnProcessId)));

  }

  private void deployCalled(
      final CamundaClient client,
      final String bpmnProcessId) {

    deploy(client, model(bpmnProcessId, task("First", bpmnProcessId)
        + "<bpmn:sequenceFlow id=\"ToTheLast\" sourceRef=\"First\" targetRef=\"Last\" /><bpmn:task id=\"Last\" />"));

  }

  private static String task(
      final String id,
      final String jobType) {

    return """
        <bpmn:serviceTask id="%s">
          <bpmn:extensionElements><zeebe:taskDefinition type="%s" /></bpmn:extensionElements>
        </bpmn:serviceTask>
        """.formatted(id, jobType);

  }

  private static BpmnModelInstance model(
      final String bpmnProcessId,
      final String content) {

    return Bpmn.readModelFromStream(
        new ByteArrayInputStream("""
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
              <bpmn:process id="%s" isExecutable="true">
                <bpmn:startEvent id="Start" />
                <bpmn:sequenceFlow id="ToTheFirst" sourceRef="Start" targetRef="First" />
                %s
                <bpmn:sequenceFlow id="ToTheEnd" sourceRef="Last" targetRef="End" />
                <bpmn:endEvent id="End" />
              </bpmn:process>
            </bpmn:definitions>
            """
            .formatted(bpmnProcessId, content).getBytes(StandardCharsets.UTF_8)));

  }

  private static void deploy(
      final CamundaClient client,
      final BpmnModelInstance model) {

    client
        .newDeployResourceCommand()
        .addProcessModel(model, "the-id-of-the-caller.bpmn")
        .send()
        .join();

  }

  private static void start(
      final CamundaClient client,
      final String bpmnProcessId,
      final String calledProcessId) {

    client
        .newCreateInstanceCommand()
        .bpmnProcessId(bpmnProcessId)
        .latestVersion()
        .variables(Map.of("id", 5, "prepared", 77, "whichProcess", calledProcessId))
        .send()
        .join();

  }

  private static void complete(
      final CamundaClient client,
      final ActivatedJob job,
      final Map<String, Object> variables) {

    client
        .newCompleteCommand(job.getKey())
        .variables(variables)
        .send()
        .join();

  }

  private static ActivatedJob jobOf(
      final CamundaClient client,
      final String jobType) {

    final var found = new AtomicReference<ActivatedJob>();
    Await.until(
        () -> {
          final List<ActivatedJob> jobs = client
              .newActivateJobsCommand()
              .jobType(jobType)
              .maxJobsToActivate(1)
              .timeout(Duration.ofMinutes(2))
              .requestTimeout(Duration.ofSeconds(2))
              .send()
              .join()
              .getJobs();
          if (jobs.isEmpty()) {
            return false;
          }
          found.set(jobs.getFirst());
          return true;
        },
        ANSWER_WITHIN, ASK_EVERY, "a job of type '%s'".formatted(jobType));
    return found.get();

  }

  private static CamundaClient client() {

    return CamundaClient
        .newClientBuilder()
        .restAddress(URI.create(restAddress()))
        .preferRestOverGrpc(true)
        .build();

  }

}
