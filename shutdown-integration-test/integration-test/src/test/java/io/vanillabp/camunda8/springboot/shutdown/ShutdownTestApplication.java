package io.vanillabp.camunda8.springboot.shutdown;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The application of the shutdown test. It holds no workflow service of its own. Its three
 * workflow modules come from three jars, one per module, and each jar carries its own
 * <code>META-INF/workflow-module</code>. Their packages lie below this one, so the scan of
 * this application finds their services, entities and repositories.
 */
@SpringBootApplication
public class ShutdownTestApplication {

}
