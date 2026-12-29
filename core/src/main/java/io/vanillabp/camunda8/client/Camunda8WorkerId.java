package io.vanillabp.camunda8.client;

import java.util.Optional;
import java.util.function.Function;

/**
 * The id of this instance of the application, which a worker takes as its name where no
 * <code>name</code> is configured. Operate shows the name next to a job, so an operator sees
 * which instance took it.
 * <p>
 * VanillaBP 1 read the id the same way, and named its workers after it. So an application which
 * sets <code>WORKER_ID</code> keeps the names it knows.
 */
final class Camunda8WorkerId {

  /**
   * The environment variable, and the system property of the same name.
   */
  static final String WORKER_ID = "WORKER_ID";

  /**
   * The second spelling of the system property.
   */
  static final String WORKER_ID_PROPERTY = "workerId";

  private Camunda8WorkerId() {
  }

  /**
   * The id of this instance.
   *
   * @return The id, empty where nobody set one
   */
  static Optional<String> ofThisInstance() {

    return find(System::getenv, System::getProperty);

  }

  /**
   * Looks for the id: the environment variable <code>WORKER_ID</code>, then the system property
   * <code>WORKER_ID</code>, then the system property <code>workerId</code>. A blank value counts
   * as not set.
   *
   * @param environment Reads an environment variable
   * @param systemProperties Reads a system property
   * @return The id, empty where nobody set one
   */
  static Optional<String> find(
      final Function<String, String> environment,
      final Function<String, String> systemProperties) {

    return Optional
        .ofNullable(environment.apply(WORKER_ID))
        .filter(id -> !id.isBlank())
        .or(() -> Optional
            .ofNullable(systemProperties.apply(WORKER_ID))
            .filter(id -> !id.isBlank()))
        .or(() -> Optional
            .ofNullable(systemProperties.apply(WORKER_ID_PROPERTY))
            .filter(id -> !id.isBlank()));

  }

}
