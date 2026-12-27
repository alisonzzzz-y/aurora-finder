import test from 'node:test'
import assert from 'node:assert/strict'
import { cloudRangeText, tonight } from '../src/components/outlook/tonight.ts'

const dark = { startUtc: '2026-12-27T17:20:00Z', endUtc: '2026-12-28T06:00:00Z' }
function facts({ now = '2026-12-27T12:00:00Z', status = 'CURRENT', threshold = 'INTERVALS_FOUND', intervals = [dark], clouds }) {
  return {
    generatedAtUtc: now,
    outlook: { nights: [{ solarDarkness: { thresholds: [
      { threshold: 'CIVIL_TWILIGHT', status: 'INTERVALS_FOUND', intervals: [{ startUtc: '2026-12-27T16:00:00Z', endUtc: '2026-12-28T08:00:00Z' }] },
      { threshold: 'NAUTICAL_TWILIGHT', status: threshold, intervals },
    ] } }] },
    cloudForecast: { status, data: { cloudForecast: Object.entries(clouds).map(([validAt, cloudCoverPercent]) => ({ validAt, cloudCoverPercent })) } },
  }
}
const clouds = {
  '2026-12-27T16:00:00Z': 0, '2026-12-27T17:00:00Z': 20.4, '2026-12-27T22:00:00Z': null,
  '2026-12-28T05:00:00Z': 84.6, '2026-12-28T06:00:00Z': 100,
}

test('covers only the dark hours', () => {
  assert.deepEqual(tonight(facts({ clouds })).clouds, { min: 20, max: 85 })
})
test('leaves out hours that have passed and keeps the hour in progress', () => {
  assert.deepEqual(tonight(facts({ clouds, now: '2026-12-28T05:30:00Z' })).clouds, { min: 85, max: 85 })
})
test('gives no cloud range for an old forecast, a finished night or a night that never gets dark', () => {
  assert.equal(tonight(facts({ clouds, status: 'EXPIRED' })).clouds, null)
  assert.equal(tonight(facts({ clouds, now: '2026-12-28T06:30:00Z' })).clouds, null)
  const bright = tonight(facts({ clouds, threshold: 'NO_INTERVAL', intervals: [] }))
  assert.equal(bright.clouds, null)
  assert.equal(bright.neverDark, true)
})
test('writes a single value without a range', () => {
  assert.equal(cloudRangeText({ min: 100, max: 100 }), '100%')
  assert.equal(cloudRangeText({ min: 20, max: 85 }), '20%–85%')
})
