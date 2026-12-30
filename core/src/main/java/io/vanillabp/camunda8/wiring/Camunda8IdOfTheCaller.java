package io.vanillabp.camunda8.wiring;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

import org.camunda.bpm.model.xml.instance.ModelElementInstance;

import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.Activity;
import io.camunda.zeebe.model.bpmn.instance.BaseElement;
import io.camunda.zeebe.model.bpmn.instance.CallActivity;
import io.camunda.zeebe.model.bpmn.instance.ExtensionElements;
import io.camunda.zeebe.model.bpmn.instance.MultiInstanceLoopCharacteristics;
import io.camunda.zeebe.model.bpmn.instance.Process;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeAdHoc;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeCalledElement;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeInput;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeIoMapping;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeLoopCharacteristics;
import io.vanillabp.integration.adapter.spi.workflowstart.CallingWorkflow;

/**
 * Keeps the id of a calling workflow and the id of the workflow it calls apart, where the two
 * work on different workflow aggregates.
 * <p>
 * This adapter keeps the id of the aggregate in a variable, named after the id attribute. By
 * default the cluster copies all variables of the caller into the called instance, and all
 * variables of the called instance back at its end. Both aggregates often name their id
 * attribute alike. Then each workflow gets the id of the other one, and with numbers as ids it
 * may go on with an aggregate which has nothing to do with it.
 * <p>
 * Two input mappings of the call activity prevent that:
 * <ul>
 * <li><b>On the way up</b>, the call activity holds a copy of the caller's own id. An id which
 * comes back is written into that copy, and the copy goes away with the call activity.</li>
 * <li><b>On the way down</b>, the variable {@link #CALLER_VARIABLE} says who the caller is. The
 * start of the called workflow reads it from its job, so the platform can tell an inherited id
 * from the id of the called workflow. The variable travels on into whatever the called workflow
 * calls. So every call which may reach a process with a reported start writes it again, also one on
 * the same aggregate. Otherwise a process two calls down would be told the wrong caller.</li>
 * </ul>
 * The copy holds the caller's own id and never <code>null</code>. The cluster hands a variable
 * which the called instance did not change past the copy to the scopes around the call activity.
 * With <code>null</code> in the copy, a called process which never writes the variable would erase
 * the caller's id.
 */
public final class Camunda8IdOfTheCaller {

  /**
   * The variable which tells a called instance who called it.
   */
  public static final String CALLER_VARIABLE = "vanillabpCaller";

  /**
   * The workflow module of the calling process. A model which was deployed before this entry was
   * written has none.
   */
  private static final String MODULE_KEY = "module";

  /** The calling process, as the cluster knows it. */
  private static final String PROCESS_KEY = "process";

  /** The name of the variable which holds the id of the caller. */
  private static final String VARIABLE_KEY = "variable";

  /** The id of the workflow aggregate of the caller. */
  private static final String ID_KEY = "id";

  private static final String PROPAGATE_ALL_PARENT_VARIABLES = "propagateAllParentVariables";

  private static final String PROPAGATE_ALL_CHILD_VARIABLES = "propagateAllChildVariables";

  /**
   * What is known about the process a call activity reaches.
   */
  public enum CalledProcess {
    /**
     * It works on the workflow aggregate of its caller, so it needs the caller's id and hands the
     * same id back.
     */
    ON_THE_SAME_AGGREGATE,
    /**
     * This application serves it on another workflow aggregate.
     */
    ON_ANOTHER_AGGREGATE,
    /**
     * This application does not serve it, or the model names it by an expression.
     */
    UNKNOWN
  }

  /**
   * What this class can say about one call activity.
   */
  public enum Protection {
    /**
     * Neither id can reach the other workflow, or the mappings which prevent it are written.
     */
    PROTECTED,
    /**
     * The model maps another value into the variable of the caller's id. A called process which
     * leaves that value as it is hands it back, past the copy which the mapping made.
     */
    THE_MODEL_MAPS_THE_VARIABLE,
    /**
     * An element around the call activity, or its own loop, has a variable of the same name. The
     * call activity then sees that value and not the id of the caller. A called process which
     * leaves it as it is hands it back to the scopes further out, over the caller's id.
     */
    THE_MODEL_SHADOWS_THE_VARIABLE,
    /**
     * The model keeps the caller's variables out of a process this application does not serve. A
     * copy of the id would be handed down against the will of the modeller, so none is written.
     */
    THE_MODEL_HANDS_NOTHING_DOWN
  }

  private Camunda8IdOfTheCaller() {
  }

  /**
   * One call activity.
   *
   * @param id The BPMN ID of the call activity
   * @param calledProcessId The process it names, as the cluster knows it, or <code>null</code>
   *          where it names the process by an expression
   */
  public record Call(
                     String id,
                     String calledProcessId) {
  }

  /**
   * The call activities of one process which call anything.
   *
   * @param model The BPMN model
   * @param bpmnProcessId The process, as the cluster knows it
   * @return The call activities, in model order
   */
  public static List<Call> callsOf(
      final BpmnModelInstance model,
      final String bpmnProcessId) {

    final var statically = Camunda8MultiInstance.calledProcessesOf(model, bpmnProcessId);
    final var calls = new ArrayList<Call>();
    for (final var callActivity : model.getModelElementsByType(CallActivity.class)) {
      final var calledElement = callActivity.getSingleExtensionElement(ZeebeCalledElement.class);
      if ((calledElement == null) || (calledElement.getProcessId() == null) || calledElement
          .getProcessId()
          .isBlank() || !bpmnProcessId.equals(Camunda8MultiInstance.owningProcessId(callActivity))) {
        continue;
      }
      calls.add(new Call(callActivity.getId(), statically.get(callActivity.getId())));
    }
    return calls;

  }

  /**
   * Writes the two mappings into a call activity, as far as it needs them.
   *
   * @param model The BPMN model, about to be deployed
   * @param callerWorkflowModuleId The workflow module of the calling process
   * @param callerBpmnProcessId The calling process, as the cluster knows it
   * @param callActivityId The call activity
   * @param idVariable The variable which holds the id of the caller's workflow aggregate
   * @param calledProcess What is known about the called process
   * @return Whether the ids are kept apart now, and why not where they are not
   */
  public static Protection protect(
      final BpmnModelInstance model,
      final String callerWorkflowModuleId,
      final String callerBpmnProcessId,
      final String callActivityId,
      final String idVariable,
      final CalledProcess calledProcess) {

    final var callActivity = Camunda8MultiInstance.callActivityOf(model, callerBpmnProcessId, callActivityId);
    if (callActivity == null) {
      return Protection.PROTECTED;
    }
    final var calledElement = callActivity.getSingleExtensionElement(ZeebeCalledElement.class);
    final var handsVariablesDown = isOn(calledElement, PROPAGATE_ALL_PARENT_VARIABLES);
    final var mapping = callActivity.getSingleExtensionElement(ZeebeIoMapping.class);
    // with an output mapping, the cluster hands back what the mapping names and nothing else
    final var takesVariablesBack = (calledProcess != CalledProcess.ON_THE_SAME_AGGREGATE) && isOn(
        calledElement, PROPAGATE_ALL_CHILD_VARIABLES) && ((mapping == null) || mapping
            .getOutputs()
            .isEmpty());

    final var ownId = "="
        + idVariable;
    final var modelled = mapping == null
        ? null
        : mapping
            .getInputs()
            .stream()
            .filter(input -> isNamed(idVariable, input.getTarget()))
            .map(ZeebeInput::getSource)
            .findFirst()
            .orElse(null);
    if ((modelled != null) && !isTheIdItself(modelled, idVariable)) {
      // the application names the called workflow itself, so the variable means what it says. A
      // caller further up may have the same number as its id. So its name must not travel on
      if (handsVariablesDown) {
        writeFirst(callActivity, CALLER_VARIABLE, "=null");
      }
      return takesVariablesBack
          ? Protection.THE_MODEL_MAPS_THE_VARIABLE
          : Protection.PROTECTED;
    }
    if (isShadowed(callActivity, idVariable)) {
      // the same holds here. An item of a loop is a usual way to name one called workflow each
      if (handsVariablesDown) {
        writeFirst(callActivity, CALLER_VARIABLE, "=null");
      }
      return takesVariablesBack
          ? Protection.THE_MODEL_SHADOWS_THE_VARIABLE
          : Protection.PROTECTED;
    }
    if (!handsVariablesDown && (modelled == null)) {
      if (!takesVariablesBack) {
        return Protection.PROTECTED;
      }
      if (calledProcess == CalledProcess.UNKNOWN) {
        return Protection.THE_MODEL_HANDS_NOTHING_DOWN;
      }
    }
    if (takesVariablesBack && (modelled == null)) {
      writeFirst(callActivity, idVariable, ownId);
    }
    // in front of every other mapping. The cluster evaluates them in order, so a mapping the
    // application wrote for the same variable must not come first
    // the id is the first entry, because an entry of a FEEL context sees the ones before it. The
    // variable may have the name of one of the other keys
    writeFirst(callActivity, CALLER_VARIABLE, "={%s: %s, %s: %s, %s: %s, %s: %s}"
        .formatted(
            ID_KEY,
            idVariable,
            MODULE_KEY,
            quoted(callerWorkflowModuleId),
            PROCESS_KEY,
            quoted(callerBpmnProcessId),
            VARIABLE_KEY,
            quoted(idVariable)));
    return Protection.PROTECTED;

  }

  /**
   * Who called the instance which carries these variables.
   *
   * @param variables The variables of the job which reports the start
   * @param idVariable Answers which variable holds the id of the started workflow, or
   *          <code>null</code> where nobody knows it. It is asked only where a caller is named
   * @param plainProcessId Turns a process id of the cluster into the one the application wrote. It
   *          gets the workflow module of the caller first, or <code>null</code> where the caller
   *          does not say it
   * @return The calling workflow, or <code>null</code> where nothing says who called, or where the
   *         caller keeps its id in a variable of another name. Then the variable of the started
   *         workflow cannot hold the id of the caller by inheritance
   */
  public static CallingWorkflow of(
      final Map<String, Object> variables,
      final Supplier<String> idVariable,
      final BinaryOperator<String> plainProcessId) {

    // nothing here trusts the value. An application may write a variable of any name
    if (!(variables.get(CALLER_VARIABLE) instanceof Map<?, ?> caller) || !(caller
        .get(PROCESS_KEY) instanceof String process) || (caller.get(ID_KEY) == null)) {
      return null;
    }
    final var idOfTheStartedWorkflow = idVariable.get();
    if ((idOfTheStartedWorkflow == null) || !idOfTheStartedWorkflow.equals(caller.get(VARIABLE_KEY))) {
      return null;
    }
    // a caller on a version which was deployed before names no module. The platform then looks
    // the process up in the module of the called one, as it did before
    final var workflowModuleId = caller.get(MODULE_KEY) instanceof String module
        ? module
        : null;
    return new CallingWorkflow(
        workflowModuleId, plainProcessId.apply(workflowModuleId, process), String.valueOf(caller.get(ID_KEY)));

  }

  /**
   * Whether a scope between the call activity and its process has a variable of its own with the
   * name of the id variable. The cluster creates such a variable for
   * <ul>
   * <li>the item of a loop, its output collection and the variable its output element names,</li>
   * <li>the input mapping of an element around the call activity,</li>
   * <li>the output collection and the output element of an ad-hoc subprocess.</li>
   * </ul>
   * An output mapping and the payload of an event are not among them. The cluster writes those
   * into the variable which is there, so the caller itself has the new value then.
   */
  private static boolean isShadowed(
      final CallActivity callActivity,
      final String idVariable) {

    for (ModelElementInstance element = callActivity; (element != null) && !(element instanceof Process); element = element
        .getParentElement()) {
      if ((element instanceof Activity activity) && (activity
          .getLoopCharacteristics() instanceof MultiInstanceLoopCharacteristics loop)) {
        final var characteristics = loop.getSingleExtensionElement(ZeebeLoopCharacteristics.class);
        if ((characteristics != null) && (isNamed(idVariable, characteristics.getInputElement()) || isNamed(
            idVariable, characteristics.getOutputCollection()) || isNamed(
                idVariable, characteristics.getOutputElement()))) {
          return true;
        }
      }
      if ((element == callActivity) || !(element instanceof BaseElement around)) {
        continue;
      }
      final var mapping = around.getSingleExtensionElement(ZeebeIoMapping.class);
      if ((mapping != null) && mapping
          .getInputs()
          .stream()
          // a copy of the id is still the id
          .filter(input -> !isTheIdItself(input.getSource(), idVariable))
          .anyMatch(input -> isNamed(idVariable, input.getTarget()))) {
        return true;
      }
      final var adHoc = around.getSingleExtensionElement(ZeebeAdHoc.class);
      if ((adHoc != null) && (isNamed(idVariable, adHoc.getOutputCollection()) || isNamed(
          idVariable, adHoc.getOutputElement()))) {
        return true;
      }
    }
    return false;

  }

  /**
   * Whether a name of the model means the variable, or a part of it like <code>id.value</code>.
   * The output element of a loop is written as an expression.
   */
  private static boolean isNamed(
      final String variable,
      final String modelled) {

    if (modelled == null) {
      return false;
    }
    final var name = modelled
        .replace(" ", "")
        .replaceFirst("^=", "");
    return name.equals(variable) || name.startsWith(variable
        + ".");

  }

  private static boolean isTheIdItself(
      final String source,
      final String idVariable) {

    return (source != null) && "=%s"
        .formatted(idVariable)
        .equals(source.replace(" ", ""));

  }

  /**
   * Whether a switch of the called element is on. It is where the model does not write it.
   */
  private static boolean isOn(
      final ZeebeCalledElement calledElement,
      final String attribute) {

    final var written = calledElement
        .getDomElement()
        .getAttribute(attribute);
    return (written == null) || !"false".equalsIgnoreCase(written.trim());

  }

  private static void writeFirst(
      final CallActivity callActivity,
      final String target,
      final String source) {

    if (callActivity.getExtensionElements() == null) {
      callActivity
          .setExtensionElements(callActivity.getModelInstance().newInstance(ExtensionElements.class));
    }
    var mapping = callActivity.getSingleExtensionElement(ZeebeIoMapping.class);
    if (mapping == null) {
      mapping = callActivity.getExtensionElements().addExtensionElement(ZeebeIoMapping.class);
    }
    // a model which comes back for a redeployment carries the mapping already
    if (mapping
        .getInputs()
        .stream()
        .anyMatch(input -> target.equals(input.getTarget()))) {
      return;
    }
    final var input = callActivity.getModelInstance().newInstance(ZeebeInput.class);
    input.setTarget(target);
    input.setSource(source);
    mapping.insertElementAfter(input, null);

  }

  private static String quoted(
      final String value) {

    return "\""
        + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        + "\"";

  }

}
