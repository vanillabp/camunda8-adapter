package io.vanillabp.camunda8.quarkus.smoke;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;
import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * A typo in the section of a Camunda 8 adapter ends the start. No configuration mapping knows the
 * key. The adapter has no build-time mapping of the prefix <code>vanillabp</code>, which would make
 * Quarkus ignore such a key.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8TypoInTheAdapterSectionEndsTheStartTest {

  private static final String TYPO = "vanillabp.adapters.c8.max-job-active";

  @RegisterExtension
  static final QuarkusExtensionTest extensionTest = new QuarkusExtensionTest()
      .setArchiveProducer(() -> ShrinkWrap
          .create(JavaArchive.class)
          .addClass(Aggregate.class)
          .addClass(SampleWorkflowService.class)
          .addClass(TestPhaseTwoOutbox.class)
          .addAsResource("application.yaml")
          .addAsResource("workflow-module-descriptor/workflow-module", "META-INF/workflow-module"))
      .overrideConfigKey(TYPO, "32")
      .assertException(throwable -> {
        final var causes = new StringBuilder();
        for (var cause = throwable; cause != null; cause = cause.getCause()) {
          causes
              .append(cause.getMessage())
              .append('\n');
        }
        final var message = causes.toString();
        Assertions.assertTrue(message.contains(TYPO), () -> "expected the typo to end the start but got:\n"
            + message);
        Assertions.assertTrue(message.contains("does not map to any root"), message);
      });

  @Test
  public void aTypoInTheAdapterSectionEndsTheStart() {
    // never runs, because the start fails as expected
  }

}
