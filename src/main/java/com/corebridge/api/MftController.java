package com.corebridge.api;

import com.corebridge.domain.DailyReconciliationSummary;
import com.corebridge.domain.DailyReconciliationSummaryRepository;
import com.corebridge.domain.MftBatchTransfer;
import com.corebridge.domain.OperationalReconciliationReport;
import com.corebridge.mft.MftOrchestrationService;
import com.corebridge.mft.ReconciliationReportCsvService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints de operación MFT (cierre diario batch + conciliación). Protegido bajo {@code
 * /api/v1/mft/**} con {@code X-API-Key}; documentado con OpenAPI/Swagger.
 */
@RestController
@RequestMapping("/api/v1/mft")
@Tag(name = "MFT", description = "Motor batch MFT/PGP/SFTP y conciliación PL/pgSQL")
public class MftController {

    private final MftOrchestrationService mftOrchestrationService;
    private final DailyReconciliationSummaryRepository reconciliationRepository;
    private final ReconciliationReportCsvService reconciliationReportCsvService;

    public MftController(
            MftOrchestrationService mftOrchestrationService,
            DailyReconciliationSummaryRepository reconciliationRepository,
            ReconciliationReportCsvService reconciliationReportCsvService) {
        this.mftOrchestrationService = mftOrchestrationService;
        this.reconciliationRepository = reconciliationRepository;
        this.reconciliationReportCsvService = reconciliationReportCsvService;
    }

    /**
     * Dispara manualmente la generación, cifrado, envío SFTP y conciliación PL/pgSQL para una
     * fecha.
     */
    @PostMapping(value = "/batches/execute", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Ejecutar cierre diario MFT",
            description =
                    "Genera lote APPROVED, cifra PGP, transfiere SFTP a /upload/outbound con"
                            + " reintentos, cuarentena en /upload/quarantine, e invoca"
                            + " reconcile_daily_batch.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Lote procesado (TRANSFERRED o QUARANTINED)",
                content = @Content(schema = @Schema(implementation = MftBatchTransfer.class))),
        @ApiResponse(
                responseCode = "400",
                description = "Fecha inválida",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "401", description = "X-API-Key inválido/ausente")
    })
    public ResponseEntity<MftBatchTransfer> execute(
            @Parameter(description = "Fecha YYYY-MM-DD", required = true, example = "2024-01-15")
                    @RequestParam(name = "date", required = true)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date) {
        MftBatchTransfer result = mftOrchestrationService.executeDailyClose(date);
        return ResponseEntity.ok(result);
    }

    /**
     * Exporta el reporte operativo de conciliación como CSV UTF-8 con BOM (Excel), listo también
     * para Power BI; rango inclusivo.
     */
    @GetMapping(value = "/reconciliation/export", produces = "text/csv")
    @Operation(
            summary = "Exportar conciliación CSV (Excel/Power BI)",
            description =
                    "CSV UTF-8 con BOM desde v_operational_reconciliation_report; Content-Disposition"
                            + " attachment reconciliation-report.csv.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "CSV descargable",
                content = @Content(schema = @Schema(implementation = String.class))),
        @ApiResponse(responseCode = "401", description = "X-API-Key inválido/ausente")
    })
    public ResponseEntity<byte[]> exportReconciliationCsv(
            @Parameter(
                            description = "Fecha inicial YYYY-MM-DD",
                            required = true,
                            example = "2024-01-01")
                    @RequestParam(name = "from", required = true)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @Parameter(
                            description = "Fecha final YYYY-MM-DD",
                            required = true,
                            example = "2024-01-31")
                    @RequestParam(name = "to", required = true)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to) {
        List<OperationalReconciliationReport> rows =
                reconciliationRepository.findOperationalReport(from, to);
        byte[] csv = reconciliationReportCsvService.toCsv(rows);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\""
                                + ReconciliationReportCsvService.EXPORT_FILENAME
                                + "\"")
                .contentType(MediaType.parseMediaType(ReconciliationReportCsvService.CONTENT_TYPE))
                .body(csv);
    }

    /** Consulta el resultado de conciliación (`MATCHED`/`DISCREPANCY`) para una fecha. */
    @GetMapping(value = "/reconciliation/{date}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Consultar conciliación diaria",
            description = "Devuelve daily_reconciliation_summary para reconciliation_date.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Conciliación encontrada",
                content =
                        @Content(
                                schema =
                                        @Schema(
                                                implementation =
                                                        DailyReconciliationSummary.class))),
        @ApiResponse(responseCode = "401", description = "X-API-Key inválido/ausente"),
        @ApiResponse(responseCode = "404", description = "Sin conciliación para la fecha")
    })
    public ResponseEntity<DailyReconciliationSummary> reconciliation(
            @Parameter(description = "Fecha YYYY-MM-DD", required = true, example = "2024-01-15")
                    @PathVariable("date")
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date) {
        return reconciliationRepository
                .findByReconciliationDate(date)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
