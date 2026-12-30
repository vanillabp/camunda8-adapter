package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The trail helps only if it is complete. So no class of this adapter sends a request past
 * {@link Camunda8Trail}, and no class writes at INFO during normal work.
 * <p>
 * Both are read off the sources, the ones of every release line included. A test which runs the
 * adapter sees only the calls it makes.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8EveryCallIsInTheTrailTest {

  /**
   * They send a request themselves, because they give up waiting on their own. Each of them
   * writes the two steps around it.
   */
  private static final Set<String> SEND_THEMSELVES = Set
      .of(
          "Camunda8Trail.java",
          "Camunda8BoundedRequest.java",
          "Camunda8ClusterWait.java",
          "Camunda8Health.java");

  /**
   * They write at INFO, and only while the application starts.
   */
  private static final Set<String> SPEAK_AT_THE_START = Set
      .of(
          "Camunda8ClientFactory.java",
          "Camunda8ClusterVersionCheck.java",
          "Camunda8ClusterWait.java",
          "Camunda8DeploymentService.java");

  private static List<Path> sources() throws IOException {

    try (Stream<Path> files = Files.walk(Path.of("src", "main"))) {
      return files
          .filter(file -> file.toString().endsWith(".java"))
          .toList();
    }

  }

  private static Set<String> classesWhich(
      final Predicate<String> question) throws IOException {

    final var found = new TreeSet<String>();
    for (final var source : sources()) {
      if (question.test(Files.readString(source))) {
        found.add(source.getFileName().toString());
      }
    }
    return found;

  }

  @Test
  @DisplayName("Every request to the cluster is written into the trail, on every release line")
  public void everyRequestIsWrittenIntoTheTrail() throws IOException {

    final var send = Pattern.compile("\\.\\s*send\\(\\)");

    assertEquals(new TreeSet<>(SEND_THEMSELVES), classesWhich(source -> send.matcher(source).find()));
    for (final var source : sources()) {
      final var text = Files.readString(source);
      if (SEND_THEMSELVES.contains(source.getFileName().toString())) {
        assertTrue(
            text.contains("calling(") && text.contains("answered(") && text.contains("refused("),
            source
                + " sends a request without writing both steps");
      }
    }

  }

  @Test
  @DisplayName("INFO is for the start only")
  public void infoIsForTheStart() throws IOException {

    final var info = Pattern.compile("log\\s*\\.\\s*info\\(");

    assertEquals(new TreeSet<>(SPEAK_AT_THE_START), classesWhich(source -> info.matcher(source).find()));

  }

}
