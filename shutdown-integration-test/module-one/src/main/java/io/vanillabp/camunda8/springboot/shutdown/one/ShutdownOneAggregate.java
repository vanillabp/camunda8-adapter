package io.vanillabp.camunda8.springboot.shutdown.one;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * The workflow aggregate of workflow module <code>shutdown-one</code>.
 */
@Entity
@Table(name = "C8_SHUTDOWN_ONE")
@Getter
@Setter
public class ShutdownOneAggregate {

  @Id
  private String id;

  /**
   * The tasks which ran, in their order.
   */
  private String stepsDone = "";

  /**
   * Set by the <code>&#64;WorkflowEnded</code> method.
   */
  private String endedAs;

}
