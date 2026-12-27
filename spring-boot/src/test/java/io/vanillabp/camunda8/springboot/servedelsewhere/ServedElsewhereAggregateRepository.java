package io.vanillabp.camunda8.springboot.servedelsewhere;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ServedElsewhereAggregateRepository extends JpaRepository<ServedElsewhereAggregate, Long> {
}
