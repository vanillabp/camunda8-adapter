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
 * An empty value of a key of this adapter which holds a time ends the start on Quarkus, as it does
 * on Spring Boot. SmallRye drops an empty value, so without the check the default would win
 * without a word. The message names the default which removing the key keeps, and only says
 * "remove the key" where the client's default or a wider level applies. The start ends before the
 * adapter talks to a cluster, so this test needs no cluster.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8EmptyTimesEndTheStartTest {

  private static final String WORKFLOW_LEVEL = "vanillabp.workflow-modules.test-app.workflows.TaskProcess.adapters.c8";

  @RegisterExtension
  static final QuarkusExtensionTest extensionTest = new QuarkusExtensionTest()
      .setArchiveProducer(() -> ShrinkWrap
          .create(JavaArchive.class)
          .addClass(Aggregate.class)
          .addClass(SampleWorkflowService.class)
          .addClass(TestPhaseTwoOutbox.class)
          .addAsResource("application.yaml")
          .addAsResource("workflow-module-descriptor/workflow-module", "META-INF/workflow-module"))
      .overrideConfigKey("vanillabp.adapters.c8.job-timeout", "")
      .overrideConfigKey("vanillabp.adapters.c8.health-timeout", "")
      .overrideConfigKey("vanillabp.adapters.c8.poll-interval", "")
      .overrideConfigKey(WORKFLOW_LEVEL
          + ".job-timeout", "")
      .assertException(throwable -> {
        final var causes = new StringBuilder();
        for (var cause = throwable; cause != null; cause = cause.getCause()) {
          causes
              .append(cause.getMessage())
              .append('\n');
        }
        final var message = causes.toString();
        Assertions.assertTrue(
            message.contains(
                "A key which holds a time takes an ISO-8601 duration only, such as 'PT10S', 'PT5M' or 'P7D'."),
            "expected the refusal of the platform's helper but got:\n"
                + message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.job-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or remove "
                    + "the key to keep the default 'PT5M'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.health-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or "
                    + "remove the key to keep the default 'PT2S'."),
            message);
        Assertions.assertTrue(
            message.contains(
                "'vanillabp.adapters.c8.poll-interval' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key."),
            message);
        Assertions.assertTrue(
            message.contains("'"
                + WORKFLOW_LEVEL
                + ".job-timeout' is empty. Write an ISO-8601 duration such as 'PT5S', or remove the key."),
            message);
      });

  @Test
  public void emptyTimesEndTheStart() {
    // never runs, because the start fails as expected
  }

}
