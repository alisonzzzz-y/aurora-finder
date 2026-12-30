import type { ObservationFacts } from '../../types/observationFacts'
import type { KpIndexRecord } from '../../types/kpIndex'

const HOUR = 3600000

type Interval = { startUtc: string; endUtc: string }

/**
 * A night in two facts: when the sky is dark enough (Sun below −12°, as in the sky conditions rule), and the
 * forecast cloud cover during the dark hours still to come. Null where that is not known. Night 0 is tonight.
 */
export function tonight(facts: Pick<ObservationFacts, 'cloudForecast' | 'outlook' | 'generatedAtUtc'>, index = 0) {
  const now = Date.parse(facts.generatedAtUtc)
  const threshold = facts.outlook.nights[index]?.solarDarkness.thresholds.find(item => item.threshold === 'NAUTICAL_TWILIGHT')
  const dark = (threshold?.intervals ?? []).filter(interval => Date.parse(interval.endUtc) > now)
  const { status, data } = facts.cloudForecast
  const clouds = status !== 'CURRENT' || !data ? [] : data.cloudForecast.flatMap(point => {
    const at = Date.parse(point.validAt)
    // An hourly value counts for the hour in progress.
    const inDark = dark.some(interval => at + HOUR > Math.max(now, Date.parse(interval.startUtc)) && at < Date.parse(interval.endUtc))
    return inDark && point.cloudCoverPercent !== null ? [point.cloudCoverPercent] : []
  })
  return {
    neverDark: threshold?.status === 'NO_INTERVAL',
    dark,
    clouds: clouds.length ? { min: Math.round(Math.min(...clouds)), max: Math.round(Math.max(...clouds)), mean: clouds.reduce((sum, value) => sum + value, 0) / clouds.length } : null,
  }
}

export function cloudRangeText(range: { min: number; max: number }) {
  return range.min === range.max ? `${range.min}%` : `${range.min}%–${range.max}%`
}

/** One line with the dark hours and clouds of tonight, or empty when neither is known. */
export function tonightText(facts: ObservationFacts, zh: boolean) {
  const { neverDark, dark, clouds } = tonight(facts)
  const clock = (instant: string) => new Intl.DateTimeFormat(zh ? 'zh-CN' : 'en-IE', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: facts.outlook.location.timezone }).format(new Date(instant))
  return [
    neverDark ? zh ? '今晚天色不会足够暗' : 'It does not get dark enough tonight'
      : dark.length > 0 && `${zh ? '今晚天色够暗' : 'Dark enough tonight'} ${dark.map(interval => `${clock(interval.startUtc)}–${clock(interval.endUtc)}`).join(zh ? '、' : ', ')}`,
    clouds && `${zh ? '云量' : 'cloud'} ${cloudRangeText(clouds)}`,
  ].filter(Boolean).join(zh ? '，' : ', ')
}

/** The usual words for cloud cover, from the average over the dark hours. */
export function cloudWord(mean: number) {
  return mean <= 25 ? 'clear' : mean <= 50 ? 'partly' : mean <= 87 ? 'mostly' : 'overcast'
}

/** The strongest three-hour Kp period that overlaps these hours and is not over yet. */
export function strongestPeriod(records: KpIndexRecord[], hours: Interval[], now: number): KpIndexRecord | null {
  return records.filter(record => {
    const start = Date.parse(record.periodStart)
    const end = start + 3 * HOUR
    return Number.isFinite(record.kp) && end > now
      && hours.some(({ startUtc, endUtc }) => end > Date.parse(startUtc) && start < Date.parse(endUtc))
  }).reduce<KpIndexRecord | null>((strongest, record) => strongest && strongest.kp >= record.kp ? strongest : record, null)
}

/** 18:00 to 06:00 on this device, for when no place is chosen. Before 06:00, tonight is the night still going on. */
export function deviceNight(index: number, now: number): Interval & { localDate: string } {
  const today = new Date(now)
  const day = today.getDate() + index - (today.getHours() < 6 ? 1 : 0)
  const start = new Date(today.getFullYear(), today.getMonth(), day, 18)
  const pad = (value: number) => String(value).padStart(2, '0')
  return {
    localDate: `${start.getFullYear()}-${pad(start.getMonth() + 1)}-${pad(start.getDate())}`,
    startUtc: start.toISOString(),
    endUtc: new Date(today.getFullYear(), today.getMonth(), day + 1, 6).toISOString(),
  }
}
