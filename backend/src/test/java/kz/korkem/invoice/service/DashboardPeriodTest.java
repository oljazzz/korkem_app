package kz.korkem.invoice.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DashboardPeriodTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static void assertPrevious(String from, String to, String pf, String pt) {
        assertArrayEquals(new LocalDate[] {d(pf), d(pt)}, DashboardService.previousPeriod(d(from), d(to)));
    }

    @Test
    void thisYearIsComparedWithTheSameDatesLastYear() {
        assertPrevious("2026-01-01", "2026-12-04", "2025-01-01", "2025-12-04");
        assertPrevious("2028-01-01", "2028-02-29", "2027-01-01", "2027-02-28");
    }

    @Test
    void aMonthIsComparedWithTheSameDaysOfTheMonthBefore() {
        assertPrevious("2026-12-01", "2026-12-04", "2026-11-01", "2026-11-04");
        assertPrevious("2026-04-01", "2026-04-30", "2026-03-01", "2026-03-31");
        assertPrevious("2026-03-01", "2026-03-31", "2026-02-01", "2026-02-28");
        assertPrevious("2026-03-01", "2026-03-30", "2026-02-01", "2026-02-28");
    }

    @Test
    void otherPeriodsAreComparedWithTheOneJustBefore() {
        assertPrevious("2026-11-05", "2026-12-04", "2026-10-06", "2026-11-04");
        assertPrevious("2026-12-04", "2026-12-04", "2026-12-03", "2026-12-03");
    }
}
