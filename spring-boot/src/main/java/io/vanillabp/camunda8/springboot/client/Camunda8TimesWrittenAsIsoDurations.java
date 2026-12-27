package io.vanillabp.camunda8.springboot.client;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.context.properties.ConfigurationPropertiesBindHandlerAdvisor;
import org.springframework.boot.context.properties.bind.AbstractBindHandler;
import org.springframework.boot.context.properties.bind.BindContext;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

import io.vanillabp.camunda8.client.Camunda8TimeKeys;
import io.vanillabp.integration.adapter.migration.config.IsoDuration;

/**
 * Reads the keys of this adapter which hold a time as text, and lets {@link IsoDuration} check
 * them before Spring Boot converts them.
 * <p>
 * Spring Boot would read <code>1500</code> as milliseconds and <code>5s</code> as five seconds,
 * while Quarkus reads <code>1500</code> as seconds. So such a value never reaches Spring Boot's
 * conversion: the bind handler skips the key, writes down what is wrong, and the overlay keeps
 * its default. {@link #check()} ends the start with all of them at once (see decision 113 in the
 * repository's DECISIONS.md). A value written as an ISO-8601 duration is bound as before.
 * <p>
 * The platform does the same for its own keys, but only while it binds its core model. The
 * overlay {@link VanillaBpCamunda8Properties} is bound on its own, so this adapter checks its
 * keys itself, at every level the overlay binds. Every other binding of the application keeps
 * Spring Boot's conversion.
 * <p>
 * The advisor runs right after the one of the platform, so its handler sits inside the one which
 * looks for keys nobody reads. That handler counts a key which was skipped here as read: it was
 * read, and refused.
 */
public final class Camunda8TimesWrittenAsIsoDurations implements ConfigurationPropertiesBindHandlerAdvisor, Ordered {

  /** What is wrong, by the key as it was written. A key bound twice is reported once. */
  private final Map<String, String> problems = new ConcurrentHashMap<>();

  private final Environment environment;

  /**
   * Built once per application context by the adapter's auto-configuration.
   *
   * @param environment Where the values of the keys are found, placeholders included
   */
  public Camunda8TimesWrittenAsIsoDurations(
      final Environment environment) {

    this.environment = environment;

  }

  @Override
  public BindHandler apply(
      final BindHandler bindHandler) {

    return new SkipsTimesWhichAreNoIsoDurations(bindHandler, environment, problems);

  }

  @Override
  public int getOrder() {

    // the platform's advisor for its own keys takes the highest precedence
    return Ordered.HIGHEST_PRECEDENCE + 1;

  }

  /**
   * Ends the start if a key of this adapter which holds a time was not written as an ISO-8601
   * duration. The bean method which builds the client registry calls it before it reads the
   * overlay.
   *
   * @throws IllegalStateException Naming every such key and what to write instead
   */
  public void check() {

    if (problems.isEmpty()) {
      return;
    }
    throw IsoDuration.refusal(List.copyOf(problems.values()));

  }

  /**
   * The handler of one binding. Spring Boot asks the advisor for a new one per
   * configuration-properties class, so it learns at its first key whether it binds the overlay.
   */
  private static final class SkipsTimesWhichAreNoIsoDurations extends AbstractBindHandler {

    private final Environment environment;

    private final Map<String, String> problems;

    private Boolean bindsTheOverlay;

    private SkipsTimesWhichAreNoIsoDurations(
        final BindHandler parent,
        final Environment environment,
        final Map<String, String> problems) {

      super(parent);
      this.environment = environment;
      this.problems = problems;

    }

    @Override
    public <T> Bindable<T> onStart(
        final ConfigurationPropertyName name,
        final Bindable<T> target,
        final BindContext context) {

      if (bindsTheOverlay == null) {
        final var type = target
            .getType()
            .resolve();
        bindsTheOverlay = (type != null) && VanillaBpCamunda8Properties.class.isAssignableFrom(type);
      }
      if (!bindsTheOverlay || (name.getNumberOfElements() == 0) || !Duration.class.equals(target
          .getType()
          .resolve())) {
        return super.onStart(name, target, context);
      }
      final var text = textOf(name, context);
      if (text == null) {
        return super.onStart(name, target, context);
      }
      final var key = printed(name);
      final var lastStep = name.getLastElement(ConfigurationPropertyName.Form.DASHED);
      final var problem = Camunda8TimeKeys.whatIsWrongWith(key, lastStep, text);
      if (problem.isEmpty()) {
        return super.onStart(name, target, context);
      }
      problems.put(key, problem.get());
      // not bound: Spring Boot's conversion must neither accept nor refuse the value
      return null;

    }

    /**
     * The value as it was written, with its placeholders resolved, in the same order of property
     * sources which Spring Boot reads.
     *
     * @return The text, or <code>null</code> if no property source has the key
     */
    private String textOf(
        final ConfigurationPropertyName name,
        final BindContext context) {

      for (final var source : context.getSources()) {
        final var property = source.getConfigurationProperty(name);
        if (property == null) {
          continue;
        }
        final var value = new PropertySourcesPlaceholdersResolver(environment).resolvePlaceholders(property
            .getValue());
        return value == null
            ? null
            : value.toString();
      }
      return null;

    }

    /**
     * The key as it was written, with its case, for the message. A map key which contains a dot
     * is written in brackets, the way Spring Boot expects it in a configuration file.
     */
    private static String printed(
        final ConfigurationPropertyName name) {

      final var result = new StringBuilder();
      for (var index = 0; index < name.getNumberOfElements(); ++index) {
        final var element = name.getElement(index, ConfigurationPropertyName.Form.ORIGINAL);
        if (name.isNumericIndex(index) || element.contains(".")) {
          result
              .append('[')
              .append(element)
              .append(']');
        } else {
          if (!result.isEmpty()) {
            result.append('.');
          }
          result.append(element);
        }
      }
      return result.toString();

    }

  }

}
