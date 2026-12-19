package io.vanillabp.camunda8.springboot.it;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * JPA workflow aggregate of the called process which is a workflow of its own. Nobody
 * starts it through the {@code ProcessService}. Its <code>&#64;WorkflowStartedByBpms</code>
 * method builds it when the call activity of the caller starts the process.
 * <p>
 * The id attribute is called <code>id</code> in both aggregates. So the variable which names
 * the caller's workflow in the cluster has the same name as the one which names the called
 * workflow, and the call activity hands it down.
 */
@Entity
@Table(name = "C8_OWN_AGGREGATE_CALLED")
@Getter
@Setter
public class OwnAggregateCalledDockerAggregate {

  @Id
  private String id;

  /**
   * The job key of the asynchronous task which the instance waits at. Its handler writes it.
   */
  private String openTaskId;

  /**
   * Set by the <code>&#64;WorkflowEnded</code> method.
   */
  private String endedAs;

}
