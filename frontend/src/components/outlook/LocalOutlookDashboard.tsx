import { ViewingConditionsSummary } from './ViewingConditionsSummary'
import { useState } from 'react'
import type { ObservationFacts } from '../../types/observationFacts'
import { useI18n } from '../../i18n'
import { CloudForecastCard } from '../weather/CloudForecastCard'
import { LocalAuroraActivityCard } from '../aurora/LocalAuroraActivityCard'
import { NightOutlookCard } from './NightOutlookCard'
import { NightDarknessChart } from './NightDarknessChart'
import { PageSection } from '../PageSection'
import { cloudRangeText, tonight } from './tonight'
import './VisualOutlook.css'

/** The place's forecast in titled sections, the first with its key result under the title. */
export function LocalOutlookDashboard({ facts }: { facts: ObservationFacts }) {
  const { language, t } = useI18n()
  const zh = language === 'zh'
  const [selectedIndex, setSelectedIndex] = useState(0)
  const { outlook } = facts
  const night = outlook.nights[selectedIndex] ?? outlook.nights[0]
  const activity = facts.auroraActivity
  const generatedAt = new Intl.DateTimeFormat(zh ? 'zh-CN' : 'en', { dateStyle: 'medium', timeStyle: 'short', timeZone: outlook.location.timezone }).format(new Date(facts.generatedAtUtc))
  const { neverDark, dark, clouds } = tonight(facts)
  const clock = (instant: string) => new Intl.DateTimeFormat(zh ? 'zh-CN' : 'en-IE', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: outlook.location.timezone }).format(new Date(instant))
  const tonightText = [
    neverDark ? zh ? '今晚天色不会足够暗' : 'It does not get dark enough tonight'
      : dark.length > 0 && `${zh ? '今晚天色够暗' : 'Dark enough tonight'} ${dark.map(interval => `${clock(interval.startUtc)}–${clock(interval.endUtc)}`).join(zh ? '、' : ', ')}`,
    clouds && `${zh ? '云量' : 'cloud'} ${cloudRangeText(clouds)}`,
  ].filter(Boolean).join(zh ? '，' : ', ')
  return <>
    {facts.sourceStatus !== 'CURRENT' && <p className="source-notice" role="status">{t('dataStatusShort')}{zh ? '：' : ': '}{t(facts.sourceStatus === 'PARTIAL' ? 'sourcesPartialShort' : 'sourceUnavailable')}</p>}
    {night && <PageSection id="night-forecast" title={zh ? '三晚的云量与天黑时间' : 'Clouds and darkness for three nights'}
      summary={tonightText || (zh ? '逐小时云量，以及天色足够暗的时段' : 'Cloud cover by hour, and when the sky is dark enough')}>
      <div className="local-night-switch" role="group" aria-label={t('chooseNight')}>
        {outlook.nights.map((item, index) => <button type="button" key={item.localDate} aria-pressed={night.localDate === item.localDate} onClick={() => setSelectedIndex(index)}>{index === 0 ? t('tonight') : `${t('nightNumber')}${index + 1}${zh ? '晚' : ''}`}</button>)}
      </div>
      <CloudForecastCard fact={facts.cloudForecast} timezone={outlook.location.timezone} night={night} auroraFact={activity} />
      <NightDarknessChart nights={outlook.nights} timezone={outlook.location.timezone} selectedIndex={selectedIndex} onSelect={setSelectedIndex} />
      <details className="visual-details"><summary>{t('nightDetails')}</summary><NightOutlookCard night={night} index={selectedIndex} timezone={outlook.location.timezone} /><p className="timestamp">{t('generatedAt')} {generatedAt}. {t('localTimeNote')}</p></details>
    </PageSection>}
    <PageSection id="current-conditions" title={zh ? '此刻的条件是怎么判断的' : 'What the current conditions are based on'}
      summary={zh ? '云量、天色、附近和远处的极光模型读数' : 'Clouds, darkness, and aurora model readings nearby and far away'}>
      <ViewingConditionsSummary facts={facts} />
      <LocalAuroraActivityCard fact={activity} timezone={outlook.location.timezone} />
    </PageSection>
  </>
}
