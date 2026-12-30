package io.vanillabp.camunda8.wiring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeInput;
import io.vanillabp.camunda8.wiring.Camunda8IdOfTheCaller.Call;
import io.vanillabp.camunda8.wiring.Camunda8IdOfTheCaller.CalledProcess;
import io.vanillabp.camunda8.wiring.Camunda8IdOfTheCaller.Protection;
import io.vanillabp.integration.adapter.spi.workflowstart.CallingWorkflow;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What the adapter writes into a call activity so that the ids of the calling and of the called
 * workflow are not mixed up, and what it reads from the variables of the called one. What the
 * cluster makes of the mappings is held by {@code Camunda8IdOfTheCallerIT}.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8IdOfTheCallerTest {

  private static final String THE_COPY = "id==id";

  private static final String THE_CALLER = "vanillabpCaller=={id: id, module: \"shop\", process: \"Ordering\", variable: \"id\"}";

  private static final String NOBODY = "vanillabpCaller==null";

  private static BpmnModelInstance aCall(
      final String attributes,
      final String mappings) {

    final var xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
          <bpmn:process id="Ordering" isExecutable="true">
            <bpmn:callActivity id="Call">
              <bpmn:extensionElements>
                <zeebe:calledElement processId="Shipping" %s />
                %s
              </bpmn:extensionElements>
            </bpmn:callActivity>
            <bpmn:subProcess id="Sub">
              <bpmn:callActivity id="CallByExpression">
                <bpmn:extensionElements><zeebe:calledElement processId="=which" /></bpmn:extensionElements>
              </bpmn:callActivity>
            </bpmn:subProcess>
            <bpmn:callActivity id="CallsNothing" />
          </bpmn:process>
          <bpmn:process id="Other" isExecutable="true">
            <bpmn:callActivity id="CallOfAnotherProcess">
              <bpmn:extensionElements><zeebe:calledElement processId="Shipping" /></bpmn:extensionElements>
            </bpmn:callActivity>
          </bpmn:process>
        </bpmn:definitions>
        """
        .formatted(attributes, mappings.isEmpty()
            ? ""
            : "<zeebe:ioMapping>%s</zeebe:ioMapping>".formatted(mappings));
    return Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

  }

  private static String input(
      final String source,
      final String target) {

    return "<zeebe:input source=\"%s\" target=\"%s\" />".formatted(source, target);

  }

  private static List<String> inputsOf(
      final BpmnModelInstance model) {

    return model
        .getModelElementsByType(ZeebeInput.class)
        .stream()
        .map(input -> "%s=%s".formatted(input.getTarget(), input.getSource()))
        .toList();

  }

  private static void assertWritten(
      final Protection expected,
      final BpmnModelInstance model,
      final CalledProcess calledProcess,
      final String... inputs) {

    assertEquals(expected, Camunda8IdOfTheCaller.protect(model, "shop", "Ordering", "Call", "id", calledProcess));
    assertEquals(Arrays.asList(inputs), inputsOf(model));

  }

  @Test
  @DisplayName("A call with the default mapping gets a copy of the id and the name of the caller")
  public void theDefaultMapping() {

    final var model = aCall("", "");
    assertWritten(Protection.PROTECTED, model, CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER, THE_COPY);
    // and the same model again, as a redeployment may bring it
    assertWritten(Protection.PROTECTED, model, CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER, THE_COPY);
    // a process nobody here serves is protected the same way
    assertWritten(Protection.PROTECTED, aCall("", ""), CalledProcess.UNKNOWN, THE_CALLER, THE_COPY);

  }

  @Test
  @DisplayName("The caller stands in front of the mappings of the application, which stay")
  public void theMappingsOfTheApplicationStay() {

    assertWritten(
        Protection.PROTECTED, aCall("", input("=total", "sum")), CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER,
        THE_COPY, "sum==total");

  }

  @Test
  @DisplayName("Where nothing comes back, only the caller is named")
  public void nothingComesBack() {

    assertWritten(Protection.PROTECTED, aCall("propagateAllChildVariables=\"false\"", ""),
        CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER);
    // an output mapping switches the rest off as well
    assertWritten(
        Protection.PROTECTED,
        aCall("", "<zeebe:output source=\"=result\" target=\"result\" />"), CalledProcess.ON_ANOTHER_AGGREGATE,
        THE_CALLER);

  }

  @Test
  @DisplayName("Where the model separates the two workflows, nothing is written")
  public void nothingTravelsAtAll() {

    assertWritten(
        Protection.PROTECTED,
        aCall("propagateAllParentVariables=\"false\" propagateAllChildVariables=\"false\"", ""),
        CalledProcess.ON_ANOTHER_AGGREGATE);

  }

  @Test
  @DisplayName("Where only the way down is switched off, the id comes back, and only a process served here is protected")
  public void onlyTheWayDownIsSwitchedOff() {

    final var attribute = "propagateAllParentVariables=\"false\"";
    assertWritten(Protection.PROTECTED, aCall(attribute, ""), CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER, THE_COPY);
    assertWritten(Protection.THE_MODEL_HANDS_NOTHING_DOWN, aCall(attribute, ""), CalledProcess.UNKNOWN);

  }

  @Test
  @DisplayName("A value the application maps into the variable is the name of the called workflow, and stays alone")
  public void theApplicationNamesTheCalledWorkflow() {

    assertWritten(
        Protection.THE_MODEL_MAPS_THE_VARIABLE, aCall("", input("=prepared", "id")), CalledProcess.ON_ANOTHER_AGGREGATE,
        NOBODY, "id==prepared");
    assertWritten(
        Protection.PROTECTED,
        aCall("propagateAllChildVariables=\"false\"", input("=prepared", "id")), CalledProcess.ON_ANOTHER_AGGREGATE,
        NOBODY, "id==prepared");
    // the own id, written by hand, is what the adapter writes
    assertWritten(Protection.PROTECTED, aCall("", input("= id", "id")), CalledProcess.ON_ANOTHER_AGGREGATE, THE_CALLER,
        "id== id");

  }

  @Test
  @DisplayName("A process on the same aggregate is told its caller, and needs no copy of the id")
  public void aProcessOnTheSameAggregate() {

    assertWritten(Protection.PROTECTED, aCall("", ""), CalledProcess.ON_THE_SAME_AGGREGATE, THE_CALLER);
    // where nothing travels down, no caller further up is named either
    assertWritten(
        Protection.PROTECTED, aCall("propagateAllParentVariables=\"false\"", ""),
        CalledProcess.ON_THE_SAME_AGGREGATE);
    assertWritten(
        Protection.PROTECTED, aCall("propagateAllParentVariables=\"false\"", input("=prepared", "id")),
        CalledProcess.ON_THE_SAME_AGGREGATE, "id==prepared");

  }

  private static void assertShadowed(
      final boolean expected,
      final String around,
      final String loopOfTheCall) {

    final var call = """
        <bpmn:callActivity id="Call">
          <bpmn:extensionElements><zeebe:calledElement processId="Shipping" /></bpmn:extensionElements>
          %s
        </bpmn:callActivity>
        """.formatted(loopOfTheCall);
    final var model = Bpmn.readModelFromStream(
        new ByteArrayInputStream("""
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="D" targetNamespace="http://bpmn.io/schema/bpmn">
              <bpmn:process id="Ordering" isExecutable="true">%s</bpmn:process>
            </bpmn:definitions>
            """
            .formatted(around.formatted(call)).getBytes(StandardCharsets.UTF_8)));

    assertEquals(
        expected
            ? Protection.THE_MODEL_SHADOWS_THE_VARIABLE
            : Protection.PROTECTED,
        Camunda8IdOfTheCaller.protect(model, "shop", "Ordering", "Call", "id", CalledProcess.ON_ANOTHER_AGGREGATE),
        around + loopOfTheCall);
    final var written = inputsOf(model);
    assertEquals(expected, written.contains(NOBODY), written::toString);
    assertEquals(!expected, written.contains(THE_CALLER), written::toString);

  }

  private static String loop(
      final String attributes) {

    return """
        <bpmn:multiInstanceLoopCharacteristics>
          <bpmn:extensionElements><zeebe:loopCharacteristics inputCollection="=ids" %s /></bpmn:extensionElements>
        </bpmn:multiInstanceLoopCharacteristics>
        """.formatted(attributes);

  }

  @Test
  @DisplayName("Another variable of the same name hides the id, wherever between the process and the call it is")
  public void anotherVariableOfTheSameName() {

    final var subprocess = "<bpmn:subProcess id=\"Sub\">%s%%s</bpmn:subProcess>";
    final var extension = "<bpmn:extensionElements>%s</bpmn:extensionElements>";
    final var adHoc = "<bpmn:adHocSubProcess id=\"Sub\"><bpmn:extensionElements><zeebe:adHoc %s /></bpmn:extensionElements>%%s</bpmn:adHocSubProcess>";
    for (final var attributes : List.of(
        "inputElement=\"id\"", "outputCollection=\"id\" outputElement=\"=1\"",
        "outputCollection=\"results\" outputElement=\"= id\"",
        "outputCollection=\"results\" outputElement=\"=id.value\"")) {
      assertShadowed(true, "%s", loop(attributes));
      assertShadowed(true, subprocess.formatted(loop(attributes)), "");
    }
    for (final var target : List.of("id", "id.value")) {
      assertShadowed(true, subprocess.formatted(extension.formatted(
          "<zeebe:ioMapping>%s</zeebe:ioMapping>".formatted(input("=other", target)))), "");
    }
    assertShadowed(true, adHoc.formatted("outputCollection=\"id\" outputElement=\"=1\""), "");
    assertShadowed(true, adHoc.formatted("outputCollection=\"results\" outputElement=\"=id\""), "");
    // two levels further out
    assertShadowed(
        true, subprocess.formatted(loop("inputElement=\"id\""))
            .formatted("<bpmn:subProcess id=\"Inner\">%s</bpmn:subProcess>"),
        "");

  }

  @Test
  @DisplayName("A loop or a subprocess with other names changes nothing, and a copy of the id is the id")
  public void otherNamesHideNothing() {

    final var subprocess = "<bpmn:subProcess id=\"Sub\"><bpmn:extensionElements><zeebe:ioMapping>%s</zeebe:ioMapping></bpmn:extensionElements>%%s</bpmn:subProcess>";
    assertShadowed(false, "%s",
        loop("inputElement=\"idOfTheItem\" outputCollection=\"ids\" outputElement=\"=result\""));
    assertShadowed(false, "%s", "<bpmn:multiInstanceLoopCharacteristics />");
    assertShadowed(false, subprocess.formatted(input("= id", "id")), "");
    assertShadowed(false, subprocess.formatted(input("=id", "orderId")), "");

  }

  @Test
  @DisplayName("Every call activity of the process is found, also inside a subprocess and by expression")
  public void theCallsOfAProcess() {

    assertEquals(
        List.of(new Call("Call", "Shipping"), new Call("CallByExpression", null)),
        Camunda8IdOfTheCaller.callsOf(aCall("", ""), "Ordering"));
    assertEquals(
        Protection.PROTECTED,
        Camunda8IdOfTheCaller.protect(aCall("", ""), "shop", "Ordering", "NoSuchElement", "id", CalledProcess.UNKNOWN));

  }

  private static CallingWorkflow callerIn(
      final Object value) {

    final var variables = new HashMap<String, Object>();
    variables.put("id", 5);
    variables.put(Camunda8IdOfTheCaller.CALLER_VARIABLE, value);
    return Camunda8IdOfTheCaller.of(variables, () -> "id", (
        module,
        process) -> process.replace("%s__".formatted(module == null
            ? "shop"
            : module), ""));

  }

  @Test
  @DisplayName("The caller is read with the plain name of its process and its id as text")
  public void theCallerIsRead() {

    assertEquals(
        new CallingWorkflow("shop", "Ordering", "5"),
        callerIn(Map.of("module", "shop", "process", "shop__Ordering", "variable", "id", "id", 5)));

  }

  @Test
  @DisplayName("A caller of another workflow module is named with its module, and its prefix is taken off")
  public void aCallerOfAnotherModule() {

    assertEquals(
        new CallingWorkflow("office", "Ordering", "5"),
        callerIn(Map.of("module", "office", "process", "office__Ordering", "variable", "id", "id", 5)));

  }

  @Test
  @DisplayName("A caller on a model which was deployed before has no module, and is named as before")
  public void aCallerWithoutAModule() {

    assertEquals(
        new CallingWorkflow(null, "Ordering", "5"),
        callerIn(Map.of("process", "shop__Ordering", "variable", "id", "id", 5)));
    assertEquals(
        new CallingWorkflow(null, "Ordering", "5"),
        callerIn(Map.of("module", 7, "process", "shop__Ordering", "variable", "id", "id", 5)),
        "an application may write a variable of any shape");

  }

  @Test
  @DisplayName("Nobody is named where the id cannot be inherited, or where the value is something else")
  public void nobodyIsNamed() {

    assertNull(callerIn(Map.of("process", "Ordering", "variable", "orderNumber", "id", 5)));
    assertNull(callerIn(Map.of("process", "Ordering", "variable", "id")));
    assertNull(callerIn(Map.of("process", 7, "variable", "id", "id", 5)));
    assertNull(callerIn("Ordering"));
    assertNull(callerIn(null));
    assertNull(Camunda8IdOfTheCaller.of(
        Map.of(Camunda8IdOfTheCaller.CALLER_VARIABLE, Map.of("process", "Ordering", "variable", "id", "id", 5)),
        () -> null,
        (
            module,
            process) -> process));

  }

}
