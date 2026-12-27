package io.vanillabp.camunda8.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The values which Maven filters into <code>camunda8-cluster.properties</code> are really
 * there in the built artifact.
 * <p>
 * Nothing else in this repository would notice a placeholder which was not replaced. The
 * integration tests here read only the image and the secondary storage. A consumer of the
 * artifact, such as an extension of the adapter, reads the client version as well. So a broken
 * filter would show up only in another repository, if at all.
 */
@ExtendWith(SuppressOutputExtension.class)
public class ClusterUnderTestValuesTest {

  /** The three keys a consumer of this artifact may read. */
  private static final List<String> FILTERED_KEYS = List
      .of("cluster.image", "cluster.secondary-storage", "client.version");

  @Test
  @DisplayName("Every value of the properties file is filtered in")
  public void everyValueIsFiltered() throws Exception {

    final var properties = new Properties();
    try (var resource = ClusterUnderTest.class.getResourceAsStream("/camunda8-cluster.properties")) {
      assertNotNull(resource, "the properties file is part of the artifact");
      properties.load(resource);
    }

    for (final var key : FILTERED_KEYS) {
      final var value = properties.getProperty(key);
      assertNotNull(value, () -> "'%s' is in the file: %s".formatted(key, properties));
      assertFalse(value.isBlank(), () -> "'%s' has a value".formatted(key));
      assertFalse(value.contains("${"), () -> "'%s' was filtered, but it reads '%s'".formatted(key, value));
    }

  }

  @Test
  @DisplayName("The client version is offered next to the image")
  public void theClientVersionIsOffered() {

    final var clientVersion = ClusterUnderTest.clientVersion();

    assertTrue(
        clientVersion.matches("\\d+\\.\\d+\\.\\d+.*"),
        () -> "a version a consumer can compare with its own client: "
            + clientVersion);
    assertEquals(
        "camunda/camunda",
        ClusterUnderTest.image().getRepository(),
        "and the image is still the one of the orchestration cluster");

  }

}
