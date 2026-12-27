package io.vanillabp.camunda8.springboot.shutdown.two;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * The workflow aggregate of workflow module <code>shutdown-two</code>.
 */
@Entity
@Table(name = "C8_SHUTDOWN_TWO")
@Getter
@Setter
public class ShutdownTwoAggregate {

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
