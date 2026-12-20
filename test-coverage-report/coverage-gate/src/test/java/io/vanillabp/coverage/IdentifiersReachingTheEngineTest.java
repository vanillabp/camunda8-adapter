package io.vanillabp.coverage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.CoverageGate;
import io.vanillabp.integration.test.utils.IdentifiersReachingTheEngine;
import io.vanillabp.integration.test.utils.IdentifiersReachingTheEngine.EngineCommand;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A BPMN error code, a message name and a signal name are scoped before they reach the
 * engine, on every path which sends one.
 * <p>
 * Under <code>use-prefix</code> the model carries each of them with the workflow module in
 * front of it. One sent without the prefix matches nothing, and nothing says so. A test for
 * each path would not find the path somebody forgets, because nobody wrote a test for it. So
 * this test reads the sources and asks the question of every call site, also of the ones added
 * later. The rule itself is the platform's, see {@link IdentifiersReachingTheEngine}.
 * <p>
 * The adapter sends no escalation code by a command, so that kind is not named here. A kind
 * which is named but never sent would fail the second test.
 */
@ExtendWith(SuppressOutputExtension.class)
public class IdentifiersReachingTheEngineTest {

  /**
   * The builder methods of the client which put an identifier into a command. Each takes the
   * identifier as its only argument. A getter of the same name, called without an argument,
   * reads a value and sends nothing, so each pattern leaves it out.
   * <ul>
   * <li>A BPMN error code goes into the command which throws an error for a job.</li>
   * <li>A message name goes into the command which publishes a message, also to start a
   * workflow.</li>
   * <li>A signal name goes into the command which broadcasts a signal.</li>
   * </ul>
   */
  private static final List<EngineCommand> COMMANDS = List
      .of(
          EngineCommand.errorCode(Pattern.compile("\\.errorCode\\s*\\((?!\\s*\\))"), 0),
          EngineCommand.messageName(Pattern.compile("\\.messageName\\s*\\((?!\\s*\\))"), 0),
          EngineCommand.signalName(Pattern.compile("\\.signalName\\s*\\((?!\\s*\\))"), 0));

  @Test
  @DisplayName("Every identifier this adapter sends to the cluster goes through a scoping helper")
  public void everyIdentifierIsScoped() {

    final var offenders = IdentifiersReachingTheEngine
        .unscopedIdentifiers(CoverageGate.repositoryRoot("coverage.repository.root"), COMMANDS);

    assertTrue(offenders.isEmpty(), () -> IdentifiersReachingTheEngine.describeUnscopedIdentifiers(offenders));

  }

  @Test
  @DisplayName("The scan finds call sites of every kind it is about")
  public void theScanFindsTheCallSites() {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");

    final var notFound = IdentifiersReachingTheEngine.kindsWithoutCallSites(root, COMMANDS);

    assertTrue(notFound.isEmpty(), () -> IdentifiersReachingTheEngine.describeKindsWithoutCallSites(root, notFound));

  }

}
