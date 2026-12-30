import type { ObservationFacts } from '../../types/observationFacts'
import { useKpIndex } from '../../hooks/useKpIndex'
import { useI18n } from '../../i18n'
import { kpStormLevel } from '../aurora/kpChartData'
import { InfoHint } from '../InfoHint'
import { cloudRangeText, cloudWord, deviceNight, strongestPeriod, tonight } from './tonight'
import './NightsAhead.css'

const text = {
  zh: {
    nights: ['今晚', '明晚'], activity: '全球极光活动', clouds: '云量', dark: '天够黑的时间', loading: '加载中…', missing: '暂无数据', neverDark: '整晚天色不够暗', allNight: '整晚',
    levels: { LOW: '较弱', MEDIUM: '中等', HIGH: '较强' }, storm: '中等偏强', words: { clear: '少云', partly: '部分有云', mostly: '云较多', overcast: '阴天' },
    choose: '选一个地点，还能看到当地的云量和天黑时间。', note: '活动越强、云越少、天越黑，条件越好。离极地越远，需要的活动越强。这不是看到极光的概率。',
    hint: '极光活动取这一晚全球 Kp 预报的最高值（0 到 9），不是当地读数。云量是天黑期间的预报范围，天够黑指太阳低于地平线 12°。来源：NOAA、MET Norway。',
  },
  en: {
    nights: ['Tonight', 'Tomorrow night'], activity: 'Global activity', clouds: 'Clouds', dark: 'Dark enough', loading: 'Loading…', missing: 'No data right now', neverDark: 'Not dark enough all night', allNight: 'All night',
    levels: { LOW: 'Low', MEDIUM: 'Moderate', HIGH: 'High' }, storm: 'Fairly high', words: { clear: 'Mostly clear', partly: 'Partly cloudy', mostly: 'Mostly cloudy', overcast: 'Overcast' },
    choose: 'Choose a place to add its clouds and dark hours.', note: 'Stronger activity, fewer clouds and a darker sky are better. Further from the poles, it takes stronger activity. This is not your chance of seeing aurora.',
    hint: 'Activity is the highest global Kp forecast (0 to 9) for the night, not a local reading. Clouds are the forecast range during the dark hours. Dark enough means the Sun is 12° below the horizon. Sources: NOAA, MET Norway.',
  },
}

/** Tonight and tomorrow night in plain words: how strong, how cloudy, how dark. */
export function NightsAhead({ facts }: { facts: ObservationFacts | null }) {
  const { language } = useI18n()
  const c = text[language]
  const locale = language === 'zh' ? 'zh-CN' : 'en-IE'
  const { records, loadedAt, status } = useKpIndex()
  const timeZone = facts?.outlook.location.timezone
  const clock = (instant: string) => new Intl.DateTimeFormat(locale, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone }).format(new Date(instant))
  const day = (localDate: string) => new Intl.DateTimeFormat(locale, { weekday: 'short', month: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(`${localDate}T12:00:00Z`))

  return <div className="nights-ahead">
    {c.nights.map((name, index) => {
      const night = facts?.outlook.nights[index]
      if (facts && !night) return null
      const local = facts ? tonight(facts, index) : null
      const window = night ? { startUtc: night.evaluationWindowStartUtc, endUtc: night.evaluationWindowEndUtc } : deviceNight(index, loadedAt)
      const peak = strongestPeriod(records, local?.dark.length ? local.dark : [window], loadedAt)
      const allNight = night?.solarDarkness.thresholds.some(item => item.threshold === 'NAUTICAL_TWILIGHT' && item.status === 'CONTINUOUS')
      return <section className="night-card" key={name} aria-label={name}>
        <header><h3>{name}</h3><span>{day(night?.localDate ?? deviceNight(index, loadedAt).localDate)}</span></header>
        <dl>
          <div><dt>{c.activity}</dt><dd>{peak
            ? <><strong className={`activity-${peak.activityLevel.toLowerCase()}`}>{peak.activityLevel === 'MEDIUM' && kpStormLevel(peak.kp) > 0 ? c.storm : c.levels[peak.activityLevel]}</strong> <small>Kp {peak.kp.toFixed(1)}</small></>
            : status === 'loading' ? c.loading : c.missing}</dd></div>
          {local && !local.neverDark && <div><dt>{c.clouds}</dt><dd>{local.clouds
            ? <><strong>{c.words[cloudWord(local.clouds.mean)]}</strong> <small>{cloudRangeText(local.clouds)}</small></>
            : c.missing}</dd></div>}
          {local && <div><dt>{c.dark}</dt><dd><strong>{local.neverDark ? c.neverDark : allNight ? c.allNight
            : local.dark.map(interval => `${clock(interval.startUtc)}–${clock(interval.endUtc)}`).join(language === 'zh' ? '、' : ', ') || c.missing}</strong></dd></div>}
        </dl>
      </section>
    })}
    <p className="nights-note"><span>{facts ? c.note : c.choose}</span><InfoHint>{facts ? c.hint : <><p>{c.hint}</p><p>{c.note}</p></>}</InfoHint></p>
  </div>
}
