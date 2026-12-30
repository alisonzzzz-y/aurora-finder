import { ViewingConditionsSummary } from './ViewingConditionsSummary'
import { useState } from 'react'
import type { ObservationFacts } from '../../types/observationFacts'
import { useI18n } from '../../i18n'
import { CloudForecastCard } from '../weather/CloudForecastCard'
import { LocalAuroraActivityCard } from '../aurora/LocalAuroraActivityCard'
import { NightOutlookCard } from './NightOutlookCard'
import { NightDarknessChart } from './NightDarknessChart'
import './VisualOutlook.css'

/** Says when part of the place's data is missing or old. */
export function SourceNotice({ facts }: { facts: ObservationFacts }) {
  const { language, t } = useI18n()
  if (facts.sourceStatus === 'CURRENT') return null
  return <p className="source-notice" role="status">{t('dataStatusShort')}{language === 'zh' ? '：' : ': '}{t(facts.sourceStatus === 'PARTIAL' ? 'sourcesPartialShort' : 'sourceUnavailable')}</p>
}

/** Cloud cover by hour and dark hours, one night at a time. */
export function NightForecast({ facts }: { facts: ObservationFacts }) {
  const { language, t } = useI18n()
  const zh = language === 'zh'
  const [selectedIndex, setSelectedIndex] = useState(0)
  const { outlook } = facts
  const night = outlook.nights[selectedIndex] ?? outlook.nights[0]
  const generatedAt = new Intl.DateTimeFormat(zh ? 'zh-CN' : 'en', { dateStyle: 'medium', timeStyle: 'short', timeZone: outlook.location.timezone }).format(new Date(facts.generatedAtUtc))
  if (!night) return null
  return <>
    <div className="local-night-switch" role="group" aria-label={t('chooseNight')}>
      {outlook.nights.map((item, index) => <button type="button" key={item.localDate} aria-pressed={night.localDate === item.localDate} onClick={() => setSelectedIndex(index)}>{index === 0 ? t('tonight') : `${t('nightNumber')}${index + 1}${zh ? '晚' : ''}`}</button>)}
    </div>
    <CloudForecastCard fact={facts.cloudForecast} timezone={outlook.location.timezone} night={night} auroraFact={facts.auroraActivity} />
    <NightDarknessChart nights={outlook.nights} timezone={outlook.location.timezone} selectedIndex={selectedIndex} onSelect={setSelectedIndex} />
    <details className="visual-details"><summary>{t('nightDetails')}</summary><NightOutlookCard night={night} index={selectedIndex} timezone={outlook.location.timezone} /><p className="timestamp">{t('generatedAt')} {generatedAt}. {t('localTimeNote')}</p></details>
  </>
}

/** What the sky conditions and model readings of the moment are based on. */
export function CurrentConditions({ facts }: { facts: ObservationFacts }) {
  return <>
    <ViewingConditionsSummary facts={facts} />
    <LocalAuroraActivityCard fact={facts.auroraActivity} timezone={facts.outlook.location.timezone} />
  </>
}
