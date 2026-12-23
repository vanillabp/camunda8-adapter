package io.vanillabp.camunda8.springboot.servedelsewhere;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * JPA workflow aggregate of the test about message events this application does not serve.
 */
@Entity
@Table(name = "C8_SERVED_ELSEWHERE_AGGREGATE")
@Getter
@Setter
public class ServedElsewhereAggregate {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  private boolean theCustomerWasNotified;

  private boolean theWorkflowEnded;

}
