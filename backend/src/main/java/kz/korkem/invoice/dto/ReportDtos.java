package kz.korkem.invoice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Response bodies of the report endpoints. */
public final class ReportDtos {

    private ReportDtos() {}

    /** Which invoices the sales report covers; every field is optional. */
    public record SalesFilter(LocalDate from, LocalDate to, Long clientId, String city, List<Long> invoiceIds) {}

    /**
     * {@code groupName} is the product a colour belongs to (equals productName for products without colours);
     * {@code groupInvoices} counts the invoices of the whole group. {@code unit} is the label of the unit the
     * quantity is in ("дана"), null when the lines used several units and the quantity is a bare sum.
     */
    public record SalesRow(String productName, String groupName, String categoryName, BigDecimal quantity,
                           BigDecimal avgPrice, BigDecimal total, BigDecimal vat, long invoices,
                           long groupInvoices, String unit) {}

    /** {@code unit}: as in {@link SalesRow}, for the total quantity. */
    public record SalesReport(LocalDate from, LocalDate to, int invoiceCount, List<SalesRow> rows,
                              BigDecimal totalQuantity, BigDecimal total, BigDecimal vat, String unit) {}

    public record Kpi(BigDecimal revenue, long invoices, BigDecimal avgCheck, BigDecimal vat, long clients) {}

    public record Point(String label, LocalDate start, BigDecimal revenue, long invoices) {}

    /** {@code id} is the client id in the top-clients list, null elsewhere. */
    public record Ranked(Long id, String name, BigDecimal revenue, BigDecimal quantity, long invoices) {}

    /**
     * {@code granularity} is "day" or "month": how {@code series} is bucketed. {@code previous} covers
     * {@code previousFrom} – {@code previousTo} (see DashboardService.previousPeriod).
     */
    public record Dashboard(LocalDate from, LocalDate to, LocalDate previousFrom, LocalDate previousTo,
                            String granularity, Kpi current, Kpi previous,
                            List<Point> series, List<Ranked> topProducts, List<Ranked> topClients,
                            List<Ranked> categories, Instant lastInvoiceAt) {}
}
