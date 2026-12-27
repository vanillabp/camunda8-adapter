package io.vanillabp.camunda8.springboot.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.vanillabp.camunda8.client.Camunda8AdapterConfiguration;
import io.vanillabp.camunda8.client.Camunda8AuthConfiguration;
import io.vanillabp.camunda8.springboot.client.VanillaBpCamunda8Properties.Camunda8ModuleScopedKeys;
import io.vanillabp.camunda8.springboot.client.VanillaBpCamunda8Properties.Camunda8ScopedKeys;
import io.vanillabp.integration.test.utils.ConfigurationSections;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * Whether every type of VanillaBP in the overlay of this adapter is a section.
 * <p>
 * The platform binds each type from <code>io.vanillabp.</code> below <code>vanillabp</code>
 * as a section, so that a section written as <code>{}</code> keeps the keys another property
 * source sets below it. A type of VanillaBP which is a single value has no keys below it and
 * would lose what the user wrote. So a single value has to be a JDK type or an enum. The test
 * only reads classes, so it needs no cluster.
 */
@ExtendWith(SuppressOutputExtension.class)
public class EveryVanillaBpTypeOfTheConfigurationIsASectionTest {

  @Test
  @DisplayName("No type of VanillaBP in the overlay is bound as a single value")
  public void noTypeOfVanillaBpIsASingleValue() {

    final var found = ConfigurationSections.singleValuesOfVanillaBp(VanillaBpCamunda8Properties.class);

    assertTrue(found.isEmpty(), ConfigurationSections.describeSingleValues(found));

  }

  @Test
  @DisplayName("The walk really reaches the nested sections")
  public void theWalkReachesWhatItClaimsTo() {

    final var sections = ConfigurationSections.sectionsOf(VanillaBpCamunda8Properties.class);

    // one section behind a map, one below that, one behind two maps and one behind three. A
    // walk which stops early fails here. Otherwise it would find nothing, and the overlay
    // would look as if it kept the rule
    assertTrue(sections.contains(Camunda8AdapterConfiguration.class), sections.toString());
    assertTrue(sections.contains(Camunda8AuthConfiguration.class), sections.toString());
    assertTrue(sections.contains(Camunda8ModuleScopedKeys.class), sections.toString());
    assertTrue(sections.contains(Camunda8ScopedKeys.class), sections.toString());

  }

}
