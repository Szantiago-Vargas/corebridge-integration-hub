package com.corebridge.domain;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA de {@link DailyReconciliationSummary}. */
@Repository
public interface DailyReconciliationSummaryRepository
        extends JpaRepository<DailyReconciliationSummary, UUID>,
                DailyReconciliationSummaryRepositoryCustom {

    Optional<DailyReconciliationSummary> findByReconciliationDate(LocalDate reconciliationDate);
}
