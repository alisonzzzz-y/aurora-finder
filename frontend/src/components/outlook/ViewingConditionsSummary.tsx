import { useEffect, useState } from 'react'
import type { ObservationFacts } from '../../types/observationFacts'
import { useI18n } from '../../i18n'
import { InfoHint } from '../InfoHint'
import { cloudRangeText, tonight } from './tonight'

export function ViewingConditionsSummary({ facts, compact = false }: { facts: ObservationFacts; compact?: boolean }) {
  const { t, language } = useI18n()
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 30000)
    return () => window.clearInterval(timer)
  }, [])
  const data = facts.viewingConditions
  const current = data?.ruleVersion === 'sky-conditions-v2' && data.validUntilUtc && Date.parse(data.validUntilUtc) > now
  const activity = facts.auroraActivity
  const localCurrent = activity.status === 'CURRENT' && activity.data?.status === 'CURRENT'
    && activity.data.forecastTime && Date.parse(activity.data.forecastTime) > now
  const localValue = localCurrent ? activity.data?.modelValue : null
  const localLevel = localValue == null ? 'insufficient_data' : localValue < 18 ? 'low' : localValue < 50 ? 'medium' : 'high'
  const time = (value: string) => new Intl.DateTimeFormat(language === 'zh' ? 'zh-CN' : 'en', {month:'short',day:'numeric',hour:'2-digit',minute:'2-digit',timeZone:facts.outlook.location.timezone,timeZoneName:'short'}).format(new Date(value))
  const horizon = data?.horizonAurora
  const horizonCurrent = horizon?.forecastTime && Date.parse(horizon.forecastTime) > now
  const level = current ? data.level : 'INSUFFICIENT_DATA'
  const labels = { HIGH: 'conditionsHigh', MEDIUM: 'conditionsMedium', LOW: 'conditionsLow', INSUFFICIENT_DATA: 'conditionsUnknown' } as const
  const reasons: Record<string, string> = {
    NOT_DARK: t('conditionsNotDark'), CLOUDY: t('conditionsCloudy'), WEAK_SIGNAL: t('conditionsWeak'),
    FAVOURABLE_FACTORS: t('conditionsFavourable'), MIXED_FACTORS: t('conditionsMixed'),
    AURORA_UNAVAILABLE: t('conditionsNoAurora'), CLOUD_UNAVAILABLE: t('conditionsNoCloud'),
    NO_SHARED_TIME: t('conditionsNoOverlap'), NO_CURRENT_CLOUD_SAMPLE: t('conditionsNoCloud'), DARKNESS_UNAVAILABLE: t('conditionsNoDarkness'),
  }
  const night = tonight(facts)
  if (compact) return <dl className="location-quick-facts" aria-live="polite">
    <div><dt>{t('nearbyActivityShort')}</dt><dd className={`local-activity-${localLevel}`}>{localValue == null ? t('conditionsNoAurora') : t(localValue < 18 ? 'localActivityLow' : localValue < 50 ? 'localActivityMedium' : 'localActivityHigh')}</dd></div>
    <div><dt>{t('conditionsTitle')}<InfoHint>{t('conditionsProbability')}</InfoHint></dt><dd className={`conditions-${level.toLowerCase()}`}>{t(labels[level])}</dd></div>
    <div><dt>{language === 'zh' ? '今晚天黑后的云量' : 'Cloud after dark tonight'}</dt><dd>{night.neverDark ? language === 'zh' ? '天色不够暗' : 'Not dark enough' : night.clouds ? cloudRangeText(night.clouds) : '—'}</dd></div>
  </dl>
  return <div className="viewing-conditions">
    <div className="conditions-sky">
    <div className="conditions-heading">{t('conditionsTitle')}<InfoHint><p>{t('conditionsRules')}</p><p>{t('conditionsProbability')}</p></InfoHint></div>
    <strong className={`conditions-level conditions-${level.toLowerCase()}`}>{t(labels[level])}</strong>
    <details className="conditions-details">
      <summary>{t('conditionsDetails')}</summary>
      {current ? <>
        <div className="conditions-factors"><span>{t('cloudCoverLegend')} {data.cloudPercent}%</span><span>{data.dark ? t('conditionsDark') : t('conditionsNotDark')}</span></div>
        {data.evaluatedAtUtc && <p><time>{time(data.evaluatedAtUtc)}</time> · {t('conditionsSample')}</p>}
      </> : <p>{data && data.level === 'INSUFFICIENT_DATA'
        ? [...new Set(data.reasons.map(reason => reasons[reason] ?? t('conditionsUnknown')))].join(' · ')
        : t('conditionsRefresh')}</p>}
    </details>
    </div>
    <div className="horizon-activity">
      <div className="conditions-heading">{t('nearbyActivityShort')}<InfoHint>{t('localAuroraNote')}</InfoHint></div>
      <strong className={`local-activity-${localLevel}`}>{localValue == null ? t('conditionsNoAurora') : `${t(localValue < 18 ? 'localActivityLow' : localValue < 50 ? 'localActivityMedium' : 'localActivityHigh')} · ${localValue}/100`}</strong>
    </div>
    <div className="horizon-activity">
      <div className="conditions-heading">{t('horizonTitle')}<InfoHint>{t('horizonRules')}</InfoHint></div>
      <strong>{t(horizonCurrent && horizon?.status === 'CANDIDATE' ? 'horizonCandidate' : horizonCurrent && horizon?.status === 'NO_CANDIDATE' ? 'horizonNone' : 'horizonUnavailable')}</strong>
      {horizonCurrent && <details className="conditions-details"><summary>{t('conditionsDetails')}</summary>
      {horizon?.forecastTime && <p><time>{time(horizon.forecastTime)}</time></p>}
      {horizonCurrent && horizon?.status === 'CANDIDATE' && <p>{t(horizon.direction === 'SOUTH' ? 'horizonSouth' : 'horizonNorth')} · {horizon.distanceKm} km · {t('horizonSignal')} {horizon.modelSignal}/100</p>}
      </details>}
    </div>
  </div>
}
