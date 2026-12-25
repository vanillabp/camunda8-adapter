package io.vanillabp.camunda8.springboot.messageevents;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * JPA workflow aggregate of the test about message events. It names the case the workflow
 * runs, and it collects what the methods did.
 */
@Entity
@Table(name = "C8_MESSAGE_EVENTS_AGGREGATE")
@Getter
@Setter
public class MessageEventsAggregate {

  /**
   * The case one workflow runs. A gateway of the model reads it.
   */
  public enum Scenario {
    NOTIFY,
    LOOP,
    REFUSED_AT_THROW,
    REFUSED_AT_END,
    LATER,
    RETRIED
  }

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Enumerated(EnumType.STRING)
  private Scenario scenario;

  /** What ran, in the order it ran. No two tokens of this model run at the same time. */
  @Column(length = 2000)
  private String whatRan = "";

  /** The id of the task which waits for a completion from outside. */
  private String openTaskId;

  public void ran(
      final String what) {

    whatRan = whatRan.isEmpty()
        ? what
        : whatRan
            + ","
            + what;

  }

}
