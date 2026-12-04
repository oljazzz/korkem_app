package kz.korkem.invoice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import kz.korkem.invoice.dto.ReportDtos.SalesFilter;
import kz.korkem.invoice.dto.ReportDtos.SalesReport;
import kz.korkem.invoice.dto.ReportDtos.SalesRow;
import kz.korkem.invoice.enums.Unit;
import kz.korkem.invoice.exception.BadRequestException;
import kz.korkem.invoice.properties.Messages;
import kz.korkem.invoice.repository.query.SalesReportQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** "Sold products" report: total quantity and amount per product over the invoices a filter selects. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class SalesReportService {

    /** Upper bound for an explicit invoice selection. */
    private static final int MAX_INVOICE_IDS = 1000;

    private final SalesReportQuery query;
    private final Messages messages;

    public SalesReport report(SalesFilter f) {
        if (f.invoiceIds() != null && f.invoiceIds().size() > MAX_INVOICE_IDS) {
            throw new BadRequestException("error.report.tooManyInvoices", String.valueOf(MAX_INVOICE_IDS));
        }
        Map<String, Long> groupInvoices = query.groupInvoices(f);
        List<SalesRow> rows = query.rows(f).stream().map(r -> toRow(r, groupInvoices)).toList();
        // Pieces and kilograms do not add up: the total carries a unit only when every line shares it
        List<String> units = rows.stream().map(SalesRow::unit).distinct().toList();
        return new SalesReport(f.from(), f.to(), query.invoiceCount(f), rows,
                sum(rows, SalesRow::quantity), sum(rows, SalesRow::total), sum(rows, SalesRow::vat),
                units.size() == 1 ? units.getFirst() : null);
    }

    /** Products without colours are their own group; the price is the average over the period. */
    private SalesRow toRow(SalesReportQuery.Row r, Map<String, Long> groupInvoices) {
        BigDecimal avgPrice = r.quantity().signum() == 0
                ? BigDecimal.ZERO : r.total().divide(r.quantity(), 2, RoundingMode.HALF_UP);
        String group = r.groupName() == null ? r.productName() : r.groupName();
        return new SalesRow(r.productName(), group, r.categoryName(), r.quantity(), avgPrice, r.total(), r.vat(),
                r.invoices(), groupInvoices.getOrDefault(group, r.invoices()), unitLabel(r.unit()));
    }

    private String unitLabel(String code) {
        if (code == null) return null;
        try {
            return messages.label("unit", Unit.valueOf(code));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static <T> BigDecimal sum(List<T> rows, Function<T, BigDecimal> f) {
        return rows.stream().map(f).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
