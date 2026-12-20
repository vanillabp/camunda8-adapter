package io.vanillabp.camunda8.springboot.shutdown.three;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShutdownThreeAggregateRepository extends JpaRepository<ShutdownThreeAggregate, String> {

}
