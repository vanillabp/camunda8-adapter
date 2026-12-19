package io.vanillabp.camunda8.springboot.shutdown.two;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShutdownTwoAggregateRepository extends JpaRepository<ShutdownTwoAggregate, String> {

}
