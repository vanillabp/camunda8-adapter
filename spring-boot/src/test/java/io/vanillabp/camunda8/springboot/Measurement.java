package io.vanillabp.camunda8.springboot;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;

/**
 * Marks a test whose purpose is a measurement and not a promise. It writes numbers into a
 * report, and those numbers only change when Camunda changes its client.
 * <p>
 * Such a test runs only in the nightly matrix. A pull request leaves it out, because the
 * build of a pull request needs the promises and not the numbers. The root POM excludes the
 * tag <code>measurement</code> from Failsafe, and the profile <code>measurements</code> lets it
 * in again. The nightly run activates that profile and uploads the reports.
 * <p>
 * The promise a measurement holds does not go with it. It stays in a cheaper test without this
 * mark, which every build runs.
 */
@Target({
    ElementType.TYPE, ElementType.METHOD
})
@Retention(RetentionPolicy.RUNTIME)
@Tag(Measurement.TAG)
public @interface Measurement {

  /** The JUnit tag which the root POM names, see the class comment. */
  String TAG = "measurement";

}
