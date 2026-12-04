package com.corebridge.mft;

import com.corebridge.domain.OperationalReconciliationReport;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Exporta {@link OperationalReconciliationReport} a CSV UTF-8 con **BOM** ({@code EF BB BF}) para
 * abrir directo en Excel; formato RFC 4180; salida lista también para Power BI.
 */
@Service
public class ReconciliationReportCsvService {

    /** Nombre de archivo sugerido. */
    public static final String EXPORT_FILENAME = "reconciliation-report.csv";

    /** BOM UTF-8 (Excel). */
    public static final String UTF8_BOM = "\uFEFF";

    /** Tipo de contenido. */
    public static final String CONTENT_TYPE = "text/csv;charset=UTF-8";

    private static final String[] HEADERS = {
        "reconciliation_date",
        "api_approved_count",
        "api_total_amount",
        "mft_reported_count",
        "mft_total_amount",
        "discrepancy_amount",
        "status",
        "executed_at",
        "transferred_count",
        "quarantined_count",
        "transferred_total_amount",
        "quarantined_total_amount"
    };

    /**
     * @param rows filas del reporte.
     * @return bytes UTF-8 con BOM.
     */
    public byte[] toCsv(List<OperationalReconciliationReport> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(UTF8_BOM);
        appendRow(sb, HEADERS);
        for (OperationalReconciliationReport r : rows) {
            appendRow(
                    sb,
                    new String[] {
                        str(r.getReconciliationDate()),
                        Integer.toString(r.getApiApprovedCount()),
                        amount(r.getApiTotalAmount()),
                        Integer.toString(r.getMftReportedCount()),
                        amount(r.getMftTotalAmount()),
                        amount(r.getDiscrepancyAmount()),
                        nullToEmpty(r.getStatus()),
                        str(r.getExecutedAt()),
                        Integer.toString(r.getTransferredCount()),
                        Integer.toString(r.getQuarantinedCount()),
                        amount(r.getTransferredTotalAmount()),
                        amount(r.getQuarantinedTotalAmount())
                    });
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRow(StringBuilder sb, String[] fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(csv(fields[i]));
        }
        sb.append("\r\n");
    }

    /** Escapa CSV RFC 4180. */
    public static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",")
                || value.contains("\"")
                || value.contains("\n")
                || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static String amount(BigDecimal v) {
        return v == null ? "0.00" : v.toPlainString();
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }
}
