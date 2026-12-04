package com.corebridge.mft;

import com.corebridge.config.CorrelationContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tarea programada de cierre diario MFT.
 *
 * <p>Desactivada por defecto; se habilita con {@code MFT_SCHEDULER_ENABLED=true} ({@code
 * mft.scheduler.enabled}). Cron configurable {@code mft.scheduler.cron} (por defecto {@code 0 0 2 *
 * * *}, 02:00 UTC; ejecuta el cierre del día anterior).
 */
@Component
@ConditionalOnProperty(
        prefix = "mft.scheduler",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = false)
public class MftBatchScheduler {

    private static final Logger log = LoggerFactory.getLogger(MftBatchScheduler.class);

    private final MftOrchestrationService mftOrchestrationService;

    public MftBatchScheduler(MftOrchestrationService mftOrchestrationService) {
        this.mftOrchestrationService = mftOrchestrationService;
    }

    /** Cierre diario automático; corre para el día anterior (UTC). */
    @Scheduled(cron = "${mft.scheduler.cron:0 0 2 * * *}", zone = "UTC")
    public void runDailyClose() {
        LocalDate targetDate = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        String correlationId = UUID.randomUUID().toString();
        MDC.put(CorrelationContext.CORRELATION_ID_MDC_KEY, correlationId);
        CorrelationContext.setCorrelationId(correlationId);
        try {
            log.info("MFT scheduled daily close for {} corr={}", targetDate, correlationId);
            mftOrchestrationService.executeDailyClose(targetDate);
        } catch (RuntimeException ex) {
            // No silent failure: logged; batch state persisted by orchestrator.
            log.error(
                    "MFT scheduled daily close failed for {} corr={}",
                    targetDate,
                    correlationId,
                    ex);
        } finally {
            MDC.remove(CorrelationContext.CORRELATION_ID_MDC_KEY);
            CorrelationContext.clear();
        }
    }
}
