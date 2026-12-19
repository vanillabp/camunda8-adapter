package io.vanillabp.camunda8.springboot.it;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * JPA workflow aggregate of the test which cancels a running instance. It says where the
 * instance waits, and it records what the application was told: the task it waits at, and how
 * the workflow ended.
 */
@Entity
@Table(name = "C8_CANCELED_AGGREGATE")
@Getter
@Setter
public class CanceledDockerAggregate {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /**
   * The job key of the asynchronous task which the instance waits at. Its handler writes it.
   */
  private String openTaskId;

  /**
   * Whether the instance waits at the Camunda user task instead of the service task. It
   * travels to the cluster as a shared value, and the gateway of the model reads it.
   */
  private boolean userTaskWanted;

  /**
   * The key of the Camunda user task which the instance waits at. The user task method
   * writes it when the task is created.
   */
  private String userTaskId;

  /**
   * Set by the <code>&#64;WorkflowEnded</code> method. So the test reads the kind which the
   * adapter reported, and not a log line.
   */
  private String endedAs;

}
