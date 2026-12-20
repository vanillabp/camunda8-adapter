package io.vanillabp.camunda8.springboot.shutdown.three;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * The workflow aggregate of workflow module <code>shutdown-three</code>.
 */
@Entity
@Table(name = "C8_SHUTDOWN_THREE")
@Getter
@Setter
public class ShutdownThreeAggregate {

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
