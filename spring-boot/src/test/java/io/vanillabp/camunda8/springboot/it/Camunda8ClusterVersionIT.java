package io.vanillabp.camunda8.springboot.it;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;

import io.vanillabp.camunda8.Camunda8ReleaseLine;
import io.vanillabp.camunda8.client.Camunda8ClusterVersionCheck;
import io.vanillabp.camunda8.springboot.TestOnTheSharedCluster;
import io.vanillabp.integration.test.utils.CapturedOutput;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A start against a real cluster compares its version with the client. The cluster of these
 * tests is built from the pin of the line, so the two have the same minor version. The start
 * says so in one INFO line, and it warns about nothing. See decision 90 in the repository's
 * DECISIONS.md.
 * <p>
 * The other verdicts need a cluster of another minor version. Starting one for each would
 * cost minutes and memory. The unit test of the check covers them instead.
 * <p>
 * The words of a warning which the first test asks NOT to be there are asserted to be there by
 * the second test. It hands the check the version of a cluster of another minor version, and no
 * cluster is asked. If the warning is reworded, that positive assertion fails, instead of the
 * negative one quietly checking nothing.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8ClusterVersionIT extends TestOnTheSharedCluster {

  /**
   * The words of the warning about a cluster of a newer minor version.
   */
  private static final String MINOR_VERSION_NEWER = "minor version newer";

  /**
   * The words of the warning about a cluster of an older minor version.
   */
  private static final String MINOR_VERSION_OLDER = "minor version older";

  @Test
  @DisplayName("A cluster of the line's minor version is named in one INFO line, and nothing is warned about")
  public void aClusterOfTheSameMinorIsAnInfo(
      final CapturedOutput output) {

    new SpringApplicationBuilder(DockerTestApplication.class)
        .run(
            "--spring.config.name=camunda8-it",
            "--spring.main.web-application-type=none",
            "--vanillabp.adapters.c8.rest-address="
                + restAddress(),
            "--vanillabp.adapters.c8.grpc-address="
                + grpcAddress())
        .close();

    // only what this test logged. The last assertion asks for a warning which is NOT there,
    // and the view of the class also holds what the tests before this one printed
    final var logged = output.getAllOfThisTest();
    final var expected = "and client %s of adapter release line %s have the same minor version"
        .formatted(Camunda8ReleaseLine.clientVersion(), Camunda8ReleaseLine.id());
    assertTrue(
        logged.contains(expected),
        "the start compared the cluster with the client: "
            + logged);
    assertTrue(
        logged.contains("Camunda8[c8]: cluster "
            + Camunda8ReleaseLine.id()
            + "."),
        "and named the version the cluster answered with: "
            + logged);
    assertFalse(
        logged.contains(MINOR_VERSION_NEWER) || logged.contains(MINOR_VERSION_OLDER),
        "a cluster of the same minor version is not warned about: "
            + logged);

  }

  @Test
  @DisplayName("A cluster of another minor version is warned about, in the words the test above looks for")
  public void aClusterOfAnotherMinorIsWarnedAbout(
      final CapturedOutput output) {

    final var line = Camunda8ReleaseLine.id().split("\\.");
    final var major = Integer.parseInt(line[0]);
    final var minor = Integer.parseInt(line[1]);

    Camunda8ClusterVersionCheck.logTheVerdict("c8-newer", major
        + "."
        + (minor + 1)
        + ".0");
    Camunda8ClusterVersionCheck.logTheVerdict("c8-older", major
        + "."
        + (minor - 1)
        + ".0");

    final var logged = output.getAllOfThisTest();
    assertTrue(
        logged.contains("Camunda8[c8-newer]: cluster "
            + major
            + "."
            + (minor + 1)
            + ".0 is one "
            + MINOR_VERSION_NEWER),
        "a cluster one minor version newer is warned about: "
            + logged);
    assertTrue(
        logged.contains("Camunda8[c8-older]: cluster "
            + major
            + "."
            + (minor - 1)
            + ".0 is one "
            + MINOR_VERSION_OLDER),
        "a cluster one minor version older is warned about: "
            + logged);

  }

}
