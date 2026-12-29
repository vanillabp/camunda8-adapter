package io.vanillabp.camunda8.quarkus.configkeys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.smallrye.config.ConfigMappings;
import io.vanillabp.camunda8.client.Camunda8ConfigurationKeys;
import io.vanillabp.camunda8.quarkus.runtime.VanillaBpCamunda8Properties;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The keys this adapter names to the platform are the keys the overlay of Quarkus binds, at each
 * of the four levels. A key which is missing in the list ends a correct start as soon as another
 * adapter names it.
 */
@ExtendWith(SuppressOutputExtension.class)
public class EveryKeyIsNamedToThePlatformTest {

  @Test
  @DisplayName("the named keys are the keys the overlay binds, at every level")
  public void theNamedKeysAreTheBoundKeys() {

    final var bound = new TreeSet<>(ConfigMappings
        .getProperties(ConfigMappings.ConfigClass.configClass(VanillaBpCamunda8Properties.class, "vanillabp"))
        .keySet());

    assertTrue(bound.contains("vanillabp.workflow-modules.*.workflows.*.tasks.*.adapters.*.max-jobs-active"),
        "the mapping reaches the task level: "
            + bound);
    assertEquals(
        String.join("\n", bound),
        String.join("\n", new TreeSet<>(Camunda8ConfigurationKeys.ofThisAdapter().getKeyPatterns())));

  }

}
