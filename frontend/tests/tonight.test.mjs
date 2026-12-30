import test from 'node:test'
import assert from 'node:assert/strict'
import { cloudRangeText, cloudWord, deviceNight, strongestPeriod, tonight } from '../src/components/outlook/tonight.ts'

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
  assert.deepEqual(tonight(facts({ clouds })).clouds, { min: 20, max: 85, mean: 52.5 })
})
test('leaves out hours that have passed and keeps the hour in progress', () => {
  assert.deepEqual(tonight(facts({ clouds, now: '2026-12-28T05:30:00Z' })).clouds, { min: 85, max: 85, mean: 84.6 })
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
test('reads another night when asked', () => {
  const both = facts({ clouds: { '2026-12-28T20:00:00Z': 10, '2026-12-28T21:00:00Z': 30 } })
  both.outlook.nights.push({ solarDarkness: { thresholds: [{ threshold: 'NAUTICAL_TWILIGHT', status: 'INTERVALS_FOUND',
    intervals: [{ startUtc: '2026-12-28T17:20:00Z', endUtc: '2026-12-29T06:00:00Z' }] }] } })
  assert.equal(tonight(both).clouds, null)
  assert.deepEqual(tonight(both, 1).clouds, { min: 10, max: 30, mean: 20 })
})
test('describes cloud cover in words', () => {
  assert.deepEqual([0, 25, 40, 70, 95].map(cloudWord), ['clear', 'clear', 'partly', 'mostly', 'overcast'])
})
test('finds the strongest activity in the dark hours that are not over', () => {
  const records = [['2026-12-27T12:00:00Z', 8], ['2026-12-27T15:00:00Z', 4], ['2026-12-27T21:00:00Z', 5], ['2026-12-28T03:00:00Z', 3], ['2026-12-28T06:00:00Z', 9]]
    .map(([periodStart, kp]) => ({ periodStart, kp }))
  assert.equal(strongestPeriod(records, [dark], Date.parse('2026-12-27T12:00:00Z')).kp, 5)
  assert.equal(strongestPeriod(records, [dark], Date.parse('2026-12-28T01:00:00Z')).kp, 3)
  assert.equal(strongestPeriod(records, [dark], Date.parse('2026-12-28T07:00:00Z')), null)
  assert.equal(strongestPeriod([], [dark], 0), null)
})
test('counts the early morning as part of the night before', () => {
  const evening = new Date(2026, 11, 31, 20).getTime()
  assert.equal(deviceNight(0, evening).localDate, '2026-12-31')
  assert.equal(deviceNight(1, evening).localDate, '2027-01-01')
  assert.equal(deviceNight(0, new Date(2027, 0, 1, 3).getTime()).localDate, '2026-12-31')
  assert.equal(Date.parse(deviceNight(0, evening).startUtc), new Date(2026, 11, 31, 18).getTime())
  assert.equal(Date.parse(deviceNight(0, evening).endUtc), new Date(2027, 0, 1, 6).getTime())
})
