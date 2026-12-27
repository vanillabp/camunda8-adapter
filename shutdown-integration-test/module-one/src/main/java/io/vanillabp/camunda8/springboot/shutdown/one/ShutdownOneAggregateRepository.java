package io.vanillabp.camunda8.springboot.shutdown.one;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShutdownOneAggregateRepository extends JpaRepository<ShutdownOneAggregate, String> {

}
