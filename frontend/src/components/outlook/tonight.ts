import type { ObservationFacts } from '../../types/observationFacts'

const HOUR = 3600000

/**
 * Tonight in two facts: when the sky is dark enough (Sun below −12°, as in the sky conditions rule), and the
 * lowest and highest forecast cloud cover during the dark hours still to come. Null where that is not known.
 */
export function tonight(facts: Pick<ObservationFacts, 'cloudForecast' | 'outlook' | 'generatedAtUtc'>) {
  const now = Date.parse(facts.generatedAtUtc)
  const threshold = facts.outlook.nights[0]?.solarDarkness.thresholds.find(item => item.threshold === 'NAUTICAL_TWILIGHT')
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
    clouds: clouds.length ? { min: Math.round(Math.min(...clouds)), max: Math.round(Math.max(...clouds)) } : null,
  }
}

export function cloudRangeText(range: { min: number; max: number }) {
  return range.min === range.max ? `${range.min}%` : `${range.min}%–${range.max}%`
}
