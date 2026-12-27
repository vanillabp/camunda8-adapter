package io.vanillabp.camunda8.springboot.messageevents;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageEventsAggregateRepository extends JpaRepository<MessageEventsAggregate, Long> {
}
