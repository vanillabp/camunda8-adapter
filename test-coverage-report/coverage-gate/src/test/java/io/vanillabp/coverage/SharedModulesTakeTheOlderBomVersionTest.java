package io.vanillabp.coverage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.w3c.dom.Element;

import io.vanillabp.integration.test.utils.CoverageGate;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * The modules which both platforms use pin each third-party version to the OLDER of the two
 * versions which the Spring Boot BOM and the Quarkus BOM manage.
 * <p>
 * A shared module inherits no platform BOM, so it has to name its versions itself. The code
 * in it runs on both platforms, so it may use only API which both versions have. The older
 * version is the one which shows that at compile time. See decision 112 in the repository's
 * DECISIONS.md.
 * <p>
 * Renovate leaves the files of the shared modules alone, because these versions move when the
 * older BOM moves and not when a library releases. So nothing else notices when a platform
 * update makes a pin wrong. This test does: it reads the two BOMs this build imports and
 * compares. When it fails, it names the module, the library, both BOM versions and the
 * version the pin should have.
 * <p>
 * A shared module writes no version at a dependency itself, neither at one of its own nor at one
 * of a plugin. Such a version would pass the comparison above unseen, so a third test fails on
 * it and asks to move the version into the module's {@code dependencyManagement}.
 * <p>
 * Which modules are shared is read from the POMs, not listed here: a module which builds a jar
 * and in whose chain of parents inside this repository no POM imports a BOM. A shared module
 * may import the Spring Boot BOM itself, behind its pins. Its own entries win over that import,
 * so the pins still decide, and the BOM only aligns the rest of its classpath. The first test
 * fails when a shared module imports any other BOM.
 * <p>
 * Lombok is the one library which the Quarkus modules pin as well. The Quarkus BOM does not
 * manage it, so {@code quarkus/pom.xml} pins the version which the Spring Boot BOM manages, and
 * the whole build translates with one Lombok. Renovate leaves that pin alone too, so a second
 * test here says when it has fallen behind the Spring Boot BOM.
 * <p>
 * The BOMs are read from the local Maven repository. The platform modules come before this
 * module in the reactor, so Maven has resolved both BOMs, and every BOM they import, by the
 * time this test runs.
 */
@ExtendWith(SuppressOutputExtension.class)
public class SharedModulesTakeTheOlderBomVersionTest {

  /** The source POM of the parent of the Quarkus modules, relative to the root. */
  private static final String QUARKUS_PARENT = "quarkus/pom.xml";

  /**
   * The property of the root POM which holds the version of the Spring Boot BOM. The Spring Boot
   * modules import that BOM through their parent, and a shared module may import it behind its
   * pins.
   */
  private static final String SPRING_BOOT_VERSION = "spring-boot.version";

  /** A property as a POM writes it, with the name of the property as the one group. */
  private static final Pattern A_PROPERTY = Pattern.compile("\\$\\{([^}]+)}");

  @Test
  @DisplayName("every pin of a shared module is the older of the two BOM versions")
  public void everyPinOfASharedModuleIsTheOlderBomVersion() throws Exception {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");
    final var springBoot = new Bom(
        "org.springframework.boot", "spring-boot-dependencies", propertyOf(root.resolve("pom.xml"),
            SPRING_BOOT_VERSION));
    final var quarkus = new Bom(
        "io.quarkus", "quarkus-bom", propertyOf(root.resolve("quarkus/pom.xml"), "quarkus.version"));

    final var findings = new ArrayList<String>();
    var pinsRead = 0;
    for (final var module : sharedModules(root)) {
      final var project = documentOf(root.resolve(module));
      for (final var pin : managedDependenciesOf(project)) {
        final var groupId = textOf(pin, "groupId");
        final var artifactId = textOf(pin, "artifactId");
        final var pinned = textOf(pin, "version");
        if ("import".equals(textOf(pin, "scope"))) {
          // the import aligns what the module does not pin. Any other BOM, or another version
          // of this one, would give the tests of a shared module versions which neither the
          // pins nor the Spring Boot modules have
          if (!"org.springframework.boot".equals(groupId) || !"spring-boot-dependencies".equals(artifactId) || !"${%s}"
              .formatted(SPRING_BOOT_VERSION).equals(pinned)) {
            findings
                .add(("  %s imports %s:%s:%s. A shared module imports only the Spring Boot BOM, "
                    + "at the version '${%s}' of the root POM.")
                    .formatted(module, groupId, artifactId, pinned, SPRING_BOOT_VERSION));
          }
          continue;
        }
        pinsRead++;
        final var bySpringBoot = springBoot.versionOf(groupId, artifactId);
        final var byQuarkus = quarkus.versionOf(groupId, artifactId);
        if (bySpringBoot.isEmpty() && byQuarkus.isEmpty()) {
          findings
              .add(("  %s pins %s:%s at %s, which neither BOM manages. A version which no BOM "
                  + "manages belongs to the dependencyManagement of the root POM.")
                  .formatted(module, groupId, artifactId, pinned));
          continue;
        }
        final var older = olderOf(bySpringBoot, byQuarkus);
        if (!older.equals(pinned)) {
          findings
              .add(("  %s pins %s:%s at %s. Spring Boot %s manages %s, Quarkus %s manages %s, so "
                  + "the pin should be %s.")
                  .formatted(module, groupId, artifactId, pinned, springBoot.version,
                      bySpringBoot.orElse("nothing"), quarkus.version,
                      byQuarkus.orElse("nothing"), older));
        }
      }
    }

    assertTrue(
        pinsRead > 0,
        "No shared module pins a version. Either the shared modules moved, or this test reads "
            + "the wrong files: "
            + sharedModules(root));
    assertTrue(
        findings.isEmpty(),
        () -> ("A shared module pins a version which is not the older of the two BOM versions:\n"
            + "%s\n"
            + "Change the pin and the comment next to it. The code of a shared module runs on "
            + "both platforms, so it compiles against the older version.")
            .formatted(String.join("\n", findings)));

  }

  @Test
  @DisplayName("a shared module writes no version at a dependency, only in its dependencyManagement")
  public void aSharedModuleWritesNoVersionAtADependency() throws Exception {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");
    final var modules = sharedModules(root);
    assertTrue(
        modules.contains("core/pom.xml"),
        "The shared modules found are "
            + modules
            + ", and core is not one of them. "
            + "Either a parent of core imports a BOM now, or this test reads the modules wrongly.");

    final var findings = new ArrayList<String>();
    for (final var module : modules) {
      final var project = documentOf(root.resolve(module));
      final var places = new ArrayList<Element>();
      places.add(project);
      final var profiles = childOf(project, "profiles");
      if (profiles != null) {
        places.addAll(childrenOf(profiles, "profile"));
      }
      for (final var place : places) {
        final var dependencies = new ArrayList<>(childrenOf(childOf(place, "dependencies"), "dependency"));
        final var build = childOf(place, "build");
        if (build != null) {
          final var plugins = new ArrayList<>(childrenOf(childOf(build, "plugins"), "plugin"));
          final var pluginManagement = childOf(build, "pluginManagement");
          if (pluginManagement != null) {
            plugins.addAll(childrenOf(childOf(pluginManagement, "plugins"), "plugin"));
          }
          for (final var plugin : plugins) {
            dependencies.addAll(childrenOf(childOf(plugin, "dependencies"), "dependency"));
          }
        }
        for (final var dependency : dependencies) {
          final var version = textOf(dependency, "version");
          if (version != null) {
            findings
                .add("  %s writes version %s at the dependency %s:%s."
                    .formatted(module, version, textOf(dependency, "groupId"),
                        textOf(dependency, "artifactId")));
          }
        }
      }
    }

    assertTrue(
        findings.isEmpty(),
        () -> ("A shared module writes a version at a dependency:\n"
            + "%s\n"
            + "Move each version into the <dependencyManagement> of that module, with a comment "
            + "which names what both BOMs manage, and remove it at the dependency. Only there "
            + "does the other test of this class compare it with the BOMs.")
            .formatted(String.join("\n", findings)));

  }

  @Test
  @DisplayName("the Quarkus modules pin the Lombok which the Spring Boot BOM manages")
  public void theQuarkusModulesPinTheLombokOfTheSpringBootBom() throws Exception {

    final var root = CoverageGate.repositoryRoot("coverage.repository.root");
    final var springBootVersion = propertyOf(root.resolve("pom.xml"), SPRING_BOOT_VERSION);
    final var springBoot = new Bom("org.springframework.boot", "spring-boot-dependencies", springBootVersion);
    final var bySpringBoot = springBoot
        .versionOf("org.projectlombok", "lombok")
        .orElseThrow(() -> new AssertionError(("Spring Boot %s manages no Lombok any more. Pin "
            + "Lombok in the root POM, where neither BOM manages it, and remove the pins in %s and "
            + "in the shared modules.").formatted(springBootVersion, QUARKUS_PARENT)));

    final var pinned = managedDependenciesOf(documentOf(root.resolve(QUARKUS_PARENT)))
        .stream()
        .filter(entry -> "org.projectlombok".equals(textOf(entry, "groupId")))
        .filter(entry -> "lombok".equals(textOf(entry, "artifactId")))
        .map(entry -> textOf(entry, "version"))
        .findFirst();
    if (pinned.isEmpty()) {
      final var byQuarkus = new Bom(
          "io.quarkus", "quarkus-bom", propertyOf(root.resolve(QUARKUS_PARENT), "quarkus.version"))
          .versionOf("org.projectlombok", "lombok");
      assertTrue(
          byQuarkus.isPresent(),
          ("%s pins no Lombok, and the Quarkus BOM manages none. The compiler's annotation "
              + "processor path needs a version in every Quarkus module. Pin "
              + "org.projectlombok:lombok at %s in the dependencyManagement of %s.")
              .formatted(QUARKUS_PARENT, bySpringBoot, QUARKUS_PARENT));
      return;
    }

    assertTrue(
        bySpringBoot.equals(pinned.get()),
        ("%s pins org.projectlombok:lombok at %s, but Spring Boot %s manages %s. Set the pin in "
            + "the dependencyManagement of %s to %s, so the Quarkus half translates with the same "
            + "Lombok as the Spring Boot half. The shared modules pin it too; the other test of "
            + "this class names them.")
            .formatted(QUARKUS_PARENT, pinned.get(), springBootVersion, bySpringBoot,
                QUARKUS_PARENT, bySpringBoot));

  }

  /** The older of two versions, or the only one there is. */
  private static String olderOf(
      final Optional<String> one,
      final Optional<String> other) {

    if (one.isEmpty()) {
      return other.orElseThrow();
    }
    if (other.isEmpty()) {
      return one.orElseThrow();
    }
    return compare(one.get(), other.get()) <= 0 ? one.get() : other.get();

  }

  /**
   * Compares two versions part by part. A part of digits is compared as a number, any other
   * part as text. That is enough for the release versions a BOM manages.
   */
  private static int compare(
      final String one,
      final String other) {

    final var ones = one.split("[.-]");
    final var others = other.split("[.-]");
    for (var i = 0; i < Math.max(ones.length, others.length); i++) {
      final var a = i < ones.length ? ones[i] : "0";
      final var b = i < others.length ? others[i] : "0";
      final int result;
      if (a.matches("\\d+") && b.matches("\\d+")) {
        result = Long.compare(Long.parseLong(a), Long.parseLong(b));
      } else {
        result = a.compareTo(b);
      }
      if (result != 0) {
        return result;
      }
    }
    return 0;

  }

  /** A BOM as the local Maven repository holds it, with the BOMs it imports. */
  private static final class Bom {

    private final String version;

    private final Element project;

    private final Map<String, String> properties = new HashMap<>();

    private Bom(
        final String groupId,
        final String artifactId,
        final String version) throws Exception {

      this.version = version;
      this.project = documentOf(fileInTheLocalRepository(groupId, artifactId, version));
      this.properties.put("project.groupId", groupId);
      this.properties.put("project.artifactId", artifactId);
      this.properties.put("project.version", version);
      final var propertiesElement = childOf(project, "properties");
      if (propertiesElement != null) {
        final var children = propertiesElement.getChildNodes();
        for (var i = 0; i < children.getLength(); i++) {
          if (children.item(i) instanceof Element property) {
            properties.put(property.getTagName(), property.getTextContent().trim());
          }
        }
      }

    }

    /**
     * The version this BOM manages for a library. An entry of the BOM itself wins over the
     * BOMs it imports, and an earlier import wins over a later one, the way Maven reads it.
     */
    private Optional<String> versionOf(
        final String groupId,
        final String artifactId) throws Exception {

      final var imports = new ArrayList<Element>();
      for (final var entry : managedDependenciesOf(project)) {
        if ("import".equals(textOf(entry, "scope"))) {
          imports.add(entry);
          continue;
        }
        if (groupId.equals(resolved(textOf(entry, "groupId"))) && artifactId
            .equals(resolved(textOf(entry, "artifactId")))) {
          return Optional.of(resolved(textOf(entry, "version")));
        }
      }
      for (final var entry : imports) {
        final var imported = new Bom(
            resolved(textOf(entry, "groupId")), resolved(textOf(entry, "artifactId")), resolved(
                textOf(entry, "version")));
        final var version = imported.versionOf(groupId, artifactId);
        if (version.isPresent()) {
          return version;
        }
      }
      return Optional.empty();

    }

    private String resolved(
        final String text) {

      if (text == null) {
        return null;
      }
      final var matcher = A_PROPERTY.matcher(text);
      final var result = new StringBuilder();
      while (matcher.find()) {
        final var value = properties.get(matcher.group(1));
        if (value == null) {
          throw new AssertionError("The BOM in %s names the property '%s', which it does not "
              .formatted(project.getOwnerDocument().getDocumentURI(), matcher.group(1))
              + "define. This test reads no parent of a BOM.");
        }
        matcher.appendReplacement(result, Matcher.quoteReplacement(resolved(value)));
      }
      matcher.appendTail(result);
      return result.toString();

    }

  }

  /**
   * The POM of an artifact in the local Maven repository, or in the repository which a build
   * names behind it with 'maven.repo.local.tail'.
   */
  private static Path fileInTheLocalRepository(
      final String groupId,
      final String artifactId,
      final String version) {

    final var relative = Path
        .of(groupId.replace('.', '/'), artifactId, version,
            "%s-%s.pom".formatted(artifactId, version));
    final var searched = new ArrayList<Path>();
    for (final var property : List.of("coverage.maven.repository", "coverage.maven.repository.tail")) {
      final var value = System.getProperty(property, "");
      // Maven hands over the name of a property which nobody set, so such a value is skipped.
      for (final var directory : value.split(",")) {
        if (directory.isBlank() || directory.contains("${")) {
          continue;
        }
        final var file = Path.of(directory.trim()).resolve(relative);
        searched.add(file);
        if (Files.isRegularFile(file)) {
          return file;
        }
      }
    }
    throw new AssertionError(("The POM of %s:%s:%s is in no local Maven repository. Searched: %s. "
        + "Run this test in a build of the whole reactor, which resolves the BOM first.")
        .formatted(groupId, artifactId, version, searched));

  }

  /**
   * The modules which both platforms use, as POM paths relative to the root: every module of the
   * reactor which builds a jar and in whose chain of parents inside this repository no POM
   * imports a BOM. The platform modules inherit the import of their platform's parent. An import
   * in the module's own POM does not count here, see the javadoc of this class.
   */
  private static List<String> sharedModules(
      final Path root) throws Exception {

    final var base = root.toAbsolutePath().normalize();
    final var result = new ArrayList<String>();
    final var pending = new ArrayList<Path>();
    pending.add(base.resolve("pom.xml"));
    while (!pending.isEmpty()) {
      final var pom = pending.remove(0);
      final var project = documentOf(pom);
      for (final var module : childrenOf(childOf(project, "modules"), "module")) {
        pending.add(pom.getParent().resolve(module.getTextContent().trim()).resolve("pom.xml"));
      }
      final var packaging = textOf(project, "packaging");
      if ((packaging == null || "jar".equals(packaging)) && !aParentImportsABom(pom)) {
        result.add(base.relativize(pom).toString().replace('\\', '/'));
      }
    }
    return result;

  }

  /** Whether a parent of this POM inside this repository imports a BOM. */
  private static boolean aParentImportsABom(
      final Path pom) throws Exception {

    var current = parentOf(pom.normalize());
    while (current != null) {
      for (final var entry : managedDependenciesOf(documentOf(current))) {
        if ("import".equals(textOf(entry, "scope"))) {
          return true;
        }
      }
      current = parentOf(current);
    }
    return false;

  }

  /** The POM of the parent inside this repository, or {@code null} where there is none. */
  private static Path parentOf(
      final Path pom) throws Exception {

    final var parent = childOf(documentOf(pom), "parent");
    if (parent == null) {
      return null;
    }
    final var relativePath = textOf(parent, "relativePath");
    // an empty relativePath says that the parent is not in this repository
    if (relativePath != null && relativePath.isEmpty()) {
      return null;
    }
    final var path = pom.getParent()
        .resolve(relativePath == null ? "../pom.xml" : relativePath);
    final var file = (Files.isDirectory(path) ? path.resolve("pom.xml") : path).normalize();
    return Files.isRegularFile(file) ? file : null;

  }

  /** The value of a property which a POM of this repository defines. */
  private static String propertyOf(
      final Path pom,
      final String name) throws Exception {

    final var properties = childOf(documentOf(pom), "properties");
    final var property = properties == null ? null : childOf(properties, name);
    if (property == null) {
      throw new AssertionError("%s defines no property '%s'. The platform BOM imported there "
          .formatted(pom, name)
          + "takes its version from it, and this test needs that version.");
    }
    return property.getTextContent().trim();

  }

  private static Element documentOf(
      final Path file) throws Exception {

    final var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(false);
    final var document = factory.newDocumentBuilder().parse(file.toFile());
    document.setDocumentURI(file.toString());
    return document.getDocumentElement();

  }

  /** The entries of {@code project/dependencyManagement/dependencies}. */
  private static List<Element> managedDependenciesOf(
      final Element project) {

    final var result = new ArrayList<Element>();
    final var management = childOf(project, "dependencyManagement");
    final var dependencies = management == null ? null : childOf(management, "dependencies");
    if (dependencies == null) {
      return result;
    }
    final var children = dependencies.getChildNodes();
    for (var i = 0; i < children.getLength(); i++) {
      if (children.item(i) instanceof Element dependency && "dependency".equals(dependency.getTagName())) {
        result.add(dependency);
      }
    }
    return result;

  }

  /** The children of an element with the given name, none when the element is missing. */
  private static List<Element> childrenOf(
      final Element parent,
      final String name) {

    final var result = new ArrayList<Element>();
    if (parent == null) {
      return result;
    }
    final var children = parent.getChildNodes();
    for (var i = 0; i < children.getLength(); i++) {
      if (children.item(i) instanceof Element child && name.equals(child.getTagName())) {
        result.add(child);
      }
    }
    return result;

  }

  private static Element childOf(
      final Element parent,
      final String name) {

    final var children = parent.getChildNodes();
    for (var i = 0; i < children.getLength(); i++) {
      if (children.item(i) instanceof Element child && name.equals(child.getTagName())) {
        return child;
      }
    }
    return null;

  }

  private static String textOf(
      final Element parent,
      final String name) {

    final var child = childOf(parent, name);
    return child == null ? null : child.getTextContent().trim();

  }

}
