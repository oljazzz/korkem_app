package kz.korkem.invoice.constants;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import kz.korkem.invoice.exception.BadRequestException;

public class DateProps {
    public static final ZoneId ZONE = ZoneId.of("Asia/Almaty");

    /** Dates outside these years are mistakes, not periods to report on. */
    public static final int MIN_YEAR = 1990;
    public static final int MAX_YEAR = 2100;

    /** Start of the day {@code from} in Almaty time; null when no lower bound. */
    public static Instant startOf(LocalDate from) {
        return from == null ? null : checked(from).atStartOfDay(ZONE).toInstant();
    }

    /**
     * End of the day {@code to} (start of the next one) in Almaty time; null when no upper bound.
     */
    public static Instant endOf(LocalDate to) {
        return to == null ? null : checked(to).plusDays(1).atStartOfDay(ZONE).toInstant();
    }

    private static LocalDate checked(LocalDate day) {
        if (day.getYear() < MIN_YEAR || day.getYear() > MAX_YEAR) throw new BadRequestException("error.report.badPeriod");
        return day;
    }
}
