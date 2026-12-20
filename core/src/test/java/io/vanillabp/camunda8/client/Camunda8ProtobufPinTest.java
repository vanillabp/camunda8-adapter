package io.vanillabp.camunda8.client;

import java.nio.file.Files;
import java.nio.file.Path;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.w3c.dom.Element;

import io.vanillabp.camunda8.Camunda8ReleaseLine;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The protobuf runtime this build puts on the classpath is at least the protobuf-java version
 * which the POM of the Camunda client of this release line declares.
 * <p>
 * The client ships generated protocol classes. Protobuf refuses a runtime which is older than
 * the gencode linked against it. That refusal arrives as an
 * <code>ExceptionInInitializerError</code> out of a static initializer. It comes on the first
 * command which touches the protocol, in whatever test happens to send it first. So the
 * number is pinned in the parent POM. This test compares the pin against what the client
 * really asks for. Its message is one sentence which names both numbers and the line to
 * change.
 * <p>
 * What the client asks for is READ, not remembered. The build copies the Camunda client's
 * own POM next to this test and reads the version it declares for <code>protobuf-java</code>.
 * That version is not always the gencode, the version the generated classes check for. But it
 * is never older than the gencode, so a runtime which reaches it also passes the check of
 * every generated class. It is the safe upper bound, and it is simple to read. What ends up
 * on the classpath is read from the runtime itself, by
 * reflection. Otherwise the compiler would inline the constants of the jar this test was
 * compiled against, and the check would compare a number with itself.
 * <p>
 * Only the ACTIVE line is checked, the line whose client is on the classpath. A pull request
 * which moves any client pin builds every line. So the client of each line meets this test.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8ProtobufPinTest {

  /** Where the build put the POM of the client this line was compiled against. */
  private static final Path CLIENT_POM = Path.of("target", "camunda-client", "camunda-client-java.pom");

  @Test
  @DisplayName("the pinned protobuf runtime is not older than the version the client's POM declares")
  public void theRuntimeIsNotOlderThanTheClientsGencode() throws Exception {

    final var declared = protobufTheClientDeclares();
    final var runtime = protobufOnTheClasspath();

    if ((declared.major() == runtime.major()) && (declared.compareTo(runtime) <= 0)) {
      return;
    }
    throw new AssertionError(
        ("The POM of Camunda client %s of release line %s declares protobuf-java %s, but this build "
            + "puts protobuf runtime %s on the classpath. Protobuf refuses a runtime which is older "
            + "than the gencode of a generated class, or of another major version, and it does so as "
            + "an ExceptionInInitializerError on the first command which uses the protocol. The "
            + "declared version is never older than that gencode. Set <protobuf.version> in the "
            + "parent pom.xml to %s (the value has to be at least the protobuf-java version which "
            + "the POM of every client pinned there declares, and a newer runtime serves an older "
            + "gencode).")
            .formatted(
                Camunda8ReleaseLine.clientVersion(),
                Camunda8ReleaseLine.id(),
                declared,
                runtime,
                declared));

  }

  /**
   * The protobuf version the client of this line declares, read from the client's own POM.
   */
  private Version protobufTheClientDeclares() throws Exception {

    if (!Files.isRegularFile(CLIENT_POM)) {
      throw new AssertionError(
          ("The Camunda client's POM is missing at '%s'. It is copied there by the "
              + "maven-dependency-plugin execution 'the-clients-own-pom' of this module, so this "
              + "test cannot run from an IDE which skipped it.").formatted(CLIENT_POM));
    }
    final var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(false);
    final var document = factory
        .newDocumentBuilder()
        .parse(CLIENT_POM.toFile());
    final var dependencies = document.getElementsByTagName("dependency");
    for (var i = 0; i < dependencies.getLength(); i++) {
      final var dependency = (Element) dependencies.item(i);
      if ("com.google.protobuf".equals(textOf(dependency, "groupId")) && "protobuf-java"
          .equals(textOf(dependency, "artifactId"))) {
        return Version.of(textOf(dependency, "version"));
      }
    }
    throw new AssertionError(
        "The POM of Camunda client %s declares no protobuf-java dependency. Either the client "
            .formatted(Camunda8ReleaseLine.clientVersion())
            + "stopped shipping generated protocol code, and then <protobuf.version> in the parent "
            + "pom.xml is dead configuration, or this test reads the wrong file.");

  }

  private static String textOf(
      final Element dependency,
      final String tagName) {

    final var elements = dependency.getElementsByTagName(tagName);
    return elements.getLength() == 0
        ? null
        : elements
            .item(0)
            .getTextContent()
            .trim();

  }

  /**
   * The protobuf runtime which really ends up on the classpath, read by reflection. The
   * compiler inlines a {@code static final int} it can see. So a direct reference would
   * report the version this test was compiled against, not the one it runs with.
   */
  private Version protobufOnTheClasspath() throws Exception {

    final var runtimeVersion = Class.forName("com.google.protobuf.RuntimeVersion");
    return new Version(
        runtimeVersion.getField("MAJOR").getInt(null), runtimeVersion.getField("MINOR").getInt(null), runtimeVersion
            .getField("PATCH").getInt(null));

  }

  /**
   * A protobuf version, comparable the way protobuf compares gencode against runtime.
   *
   * @param major The major version
   * @param minor The minor version
   * @param patch The patch version
   */
  private record Version(
                         int major,
                         int minor,
                         int patch) implements Comparable<Version> {

    static Version of(
        final String version) {

      final var withoutQualifier = version.split("-", 2)[0];
      final var parts = withoutQualifier.split("\\.");
      return new Version(
          Integer.parseInt(parts[0]), parts.length > 1
              ? Integer.parseInt(parts[1])
              : 0, parts.length > 2
                  ? Integer.parseInt(parts[2])
                  : 0);

    }

    @Override
    public int compareTo(
        final Version other) {

      if (major != other.major) {
        return Integer.compare(major, other.major);
      }
      if (minor != other.minor) {
        return Integer.compare(minor, other.minor);
      }
      return Integer.compare(patch, other.patch);

    }

    @Override
    public String toString() {

      return "%d.%d.%d".formatted(major, minor, patch);

    }

  }

}
