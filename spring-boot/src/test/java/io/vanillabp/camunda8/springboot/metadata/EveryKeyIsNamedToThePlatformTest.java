package io.vanillabp.camunda8.springboot.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import io.vanillabp.camunda8.Camunda8Adapter;
import io.vanillabp.camunda8.springboot.client.Camunda8ClientAutoConfiguration;
import io.vanillabp.camunda8.springboot.client.VanillaBpCamunda8Properties;
import io.vanillabp.integration.adapter.spi.AdapterConfigurationKeys;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The keys this adapter names to the platform are the keys the overlay of Spring Boot binds, at each
 * of the four levels. A key which is missing in the list ends a correct start as soon as another
 * adapter names it.
 */
@ExtendWith(SuppressOutputExtension.class)
public class EveryKeyIsNamedToThePlatformTest {

  @Test
  @DisplayName("the named keys are the keys the overlay binds, at every level")
  public void theNamedKeysAreTheBoundKeys() {

    final var bound = new TreeMap<String, Type>();
    EveryKeyIsKnownToTheIdeTest.collectKeys("vanillabp", VanillaBpCamunda8Properties.class, bound);
    // the walk also lists each map by its own name, and a map is no key
    bound.values().removeIf(type -> type instanceof ParameterizedType);

    final var named = Camunda8ClientAutoConfiguration.camunda8AdapterConfigurationKeys();

    assertEquals(Camunda8Adapter.ADAPTER_TYPE, named.getAdapterType());
    assertTrue(bound.containsKey("vanillabp.workflow-modules.*.workflows.*.tasks.*.adapters.*.max-jobs-active"),
        "the walk reaches the task level: "
            + bound.keySet());
    assertEquals(
        String.join("\n", bound.keySet()),
        String.join("\n", new TreeSet<>(named.getKeyPatterns())));

  }

  @Test
  @DisplayName("the platform finds the keys as a bean")
  public void theKeysAreABean() {

    new ApplicationContextRunner()
        .withPropertyValues("vanillabp.adapters.c8.type=camunda8", "vanillabp.adapters.c8.job-lease=do-not-use")
        .withConfiguration(AutoConfigurations.of(Camunda8ClientAutoConfiguration.class))
        .run(context -> assertEquals(
            Camunda8Adapter.ADAPTER_TYPE, context.getBean(AdapterConfigurationKeys.class).getAdapterType()));

  }

}
