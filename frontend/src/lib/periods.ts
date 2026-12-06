import { isoDay } from './format'

/** The one set of period shortcuts used everywhere (dashboard, reports). */
export type PeriodKey = 'today' | '7d' | '1m' | '12m' | 'all'

/**
 * Labels are in kk.json under period.preset.<key>. Each one ends today and none overlaps another:
 * "this month" and "this year" were near-copies, and in December "this year" was "12 months".
 */
export const PERIODS: { key: PeriodKey }[] = [{ key: 'today' }, { key: '7d' }, { key: '1m' }, { key: '12m' }, { key: 'all' }]

/** First day with data in this system (legacy invoices start in 2022). */
const EARLIEST = '2022-01-01'

/** [from, to] as YYYY-MM-DD in Almaty time, both inclusive. */
export function periodRange(key: PeriodKey, now = new Date()): [string, string] {
  const today = isoDay(now)
  const daysAgo = (n: number) => isoDay(new Date(now.getTime() - n * 86400000))
  switch (key) {
    case 'today':
      return [today, today]
    case '7d':
      return [daysAgo(6), today]
    case '1m':
      return [monthsBack(today, 1), today]
    case '12m':
      return [monthsBack(today, 12), today]
    case 'all':
      return [EARLIEST, today]
  }
}

/** The shortcut that produces exactly this range, if any. */
export function matchPeriod(from: string, to: string): PeriodKey | null {
  return PERIODS.find((p) => {
    const [f, t] = periodRange(p.key)
    return f === from && t === to
  })?.key ?? null
}

/** The day after the same date `months` months back (31 March, 1 month → 1 March): with today, a whole span. */
function monthsBack(today: string, months: number) {
  const [y, m, d] = today.split('-').map(Number)
  const lastDay = new Date(Date.UTC(y, m - 1 - months + 1, 0)).getUTCDate()
  const back = Date.UTC(y, m - 1 - months, Math.min(d, lastDay))
  return isoDay(new Date(back + 86400000))
}
