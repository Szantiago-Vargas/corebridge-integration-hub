package com.corebridge.domain;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDate;
import org.springframework.transaction.annotation.Transactional;

/** Implementación custom de Spring Data JPA; el nombre debe terminar en {@code Impl}. */
public class DailyReconciliationSummaryRepositoryImpl
        implements DailyReconciliationSummaryRepositoryCustom {

    @PersistenceContext private EntityManager entityManager;

    @Override
    @Transactional
    public void reconcileDailyBatch(LocalDate targetDate) {
        entityManager
                .createNativeQuery("SELECT reconcile_daily_batch(?1)")
                .setParameter(1, targetDate)
                .getResultList();
    }
}
