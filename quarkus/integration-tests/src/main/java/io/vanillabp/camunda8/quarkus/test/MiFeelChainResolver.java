package io.vanillabp.camunda8.quarkus.test;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import io.vanillabp.spi.service.MultiInstanceElementResolver;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Writes down every iteration which the task of a process called by an expression was told
 * about, in the order it arrived. It is a resolver and not one parameter per level. A call
 * which loses the chain then reports "nothing" instead of failing on a missing level.
 * <p>
 * Nothing injects this bean. Only the annotation of the task method names it, and Quarkus
 * removes a bean nobody injects while it builds the application. The platform keeps every
 * resolver which an annotation in the index names, and this class is part of the application,
 * which Quarkus always indexes. So it needs no Jandex entry of its own. A resolver in a jar of
 * its own would need one.
 */
@ApplicationScoped
public class MiFeelChainResolver implements MultiInstanceElementResolver<C8E2eAggregate, String> {

  /** What this resolver reads. All of it belongs to the calling process. */
  @Override
  public Collection<String> getNames() {

    return List.of("MIF_Clean", "MIF_CallClean");

  }

  @Override
  public String resolve(
      final C8E2eAggregate workflowAggregate,
      final Map<String, MultiInstance<Object>> multiInstances) {

    if (multiInstances.isEmpty()) {
      return "nothing";
    }
    return multiInstances
        .entrySet()
        .stream()
        .map(
            level -> "%s:%s#%d/%d"
                .formatted(
                    level.getKey(),
                    level.getValue().getElement(),
                    level.getValue().getIndex(),
                    level.getValue().getTotal()))
        .collect(Collectors.joining(">"));

  }

}
