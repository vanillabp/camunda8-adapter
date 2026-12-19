package io.vanillabp.coverage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.CoverageGate;
import io.vanillabp.integration.test.utils.ErrorCodesReachingTheEngine;
import io.vanillabp.integration.test.utils.ErrorCodesReachingTheEngine.ErrorCommand;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A BPMN error code is scoped before it reaches the cluster, on every path which sends one.
 * <p>
 * Under <code>use-prefix</code> the error codes of a model are deployed with the workflow
 * module in front of them. A code sent without that prefix is caught by no boundary event, and
 * nothing says so. A test for each path would not find the path which forgets the scoping,
 * because that is the path nobody wrote a test for. So this test reads the sources and asks
 * every call site, including the ones added later.
 * <p>
 * The shared scan reads <code>src/main/java</code> and not the source trees per release line.
 * So code which throws a BPMN error belongs in the shared tree.
 */
@ExtendWith(SuppressOutputExtension.class)
public class ErrorCodesReachingTheEngineTest {

  /**
   * The builder method of the client which puts a BPMN error code into a command. The error
   * code is its only argument. A getter of the same name, called without an argument, reads a
   * code and sends nothing, so the pattern leaves it out.
   */
  private static final List<ErrorCommand> COMMANDS = List
      .of(new ErrorCommand(Pattern.compile("\\.errorCode\\s*\\((?!\\s*\\))"), 0));

  @Test
  @DisplayName("Every error code this adapter sends to the cluster goes through the scoping helper")
  public void everyErrorCodeIsScoped() {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");

    final var offenders = ErrorCodesReachingTheEngine.unscopedErrorCodes(root, COMMANDS);

    assertTrue(
        offenders.isEmpty(),
        () -> ErrorCodesReachingTheEngine.describeUnscopedErrorCodes(offenders));

  }

  @Test
  @DisplayName("The scan finds the call sites it is about")
  public void theScanFindsSomething() {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");

    final var callSites = ErrorCodesReachingTheEngine.callSites(root, COMMANDS);

    assertTrue(
        callSites > 0,
        () -> "The check above read the sources below '"
            + root
            + "' and found no place at all where an error code reaches the cluster. Either the "
            + "client renamed its builder method, in which case the check has to learn the new "
            + "name, or it is looking in the wrong directory. Until then it holds nothing.");

  }

}
