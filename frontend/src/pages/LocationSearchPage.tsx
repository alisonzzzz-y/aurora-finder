import { PopularPlaces } from '../components/location/PopularPlaces'
import { NearbyComparison } from '../components/location/NearbyComparison'
import { StormActivityAlert } from '../components/aurora/StormActivityAlert'
import { ViewingConditionsSummary } from '../components/outlook/ViewingConditionsSummary'
import { AuroraCameras, ObservationHistory, RegionalActivity, SolarWind } from '../components/monitoring/MonitoringSections'
import { InfoHint } from '../components/InfoHint'
import { PageSection } from '../components/PageSection'
import { PlaceComparison } from '../components/location/PlaceComparison'
import { LocationSearch } from '../components/location/LocationSearch'
import { CurrentConditions, NightForecast, SourceNotice } from '../components/outlook/LocalOutlookDashboard'
import { NightsAhead } from '../components/outlook/NightsAhead'
import { tonightText } from '../components/outlook/tonight'
import { DataPanel, type DataGroup, type DataSection } from '../components/DataPanel'
import { LatestAuroraForecast } from '../components/aurora/LatestAuroraForecast'
import { CurrentActivityAreas } from '../components/aurora/CurrentActivityAreas'
import { HistoricalReportsChart } from '../components/aurora/HistoricalReportsChart'
import { NextAuroraStormForecast } from '../components/aurora/NextAuroraStormForecast'
import { AuroraResources } from '../components/aurora/AuroraResources'
import type { Location } from '../types/location'
import type { ObservationFacts } from '../types/observationFacts'
import { localizeError, useI18n } from '../i18n'
import { useAuroraMapData } from '../hooks/useAuroraMapData'
import { lazy, Suspense, useMemo, useState } from 'react'
import { useActivityAreaNames } from '../hooks/useActivityAreaNames'
import { strongestDistinctPoints } from '../components/aurora/activityPoints'
import { placeLabel, timezoneLabel } from '../components/location/placeLabel'
import { useLocalizedPlace } from '../hooks/useLocalizedPlace'

const AuroraMap = lazy(() => import('../components/aurora/AuroraMap').then(module => ({ default: module.AuroraMap })))

type Props = {
  busy: boolean
  facts: ObservationFacts | null
  error: string
  onSelect: (location: Location) => void
  /** Phones show a short page. The detailed sections are in the menu panel. */
  phone: boolean
  panel: string | null
  onPanel: (view: string | null) => void
}

const text = {
  zh: {
    night: '三晚的云量与天黑时间', nightSummary: '逐小时云量，以及天色足够暗的时段', now: '此刻的条件是怎么判断的', nowSummary: '云量、天色、附近和远处的极光模型读数', nights: '今晚和明晚', areasSummary: '估算活动强度最高的几个区域', moreData: '更多数据', moreDataSummary: '详细预报、附近地点、摄像头、太阳风、历史等', ofPlace: '地点对比', addThis: '加入对比：',
    search: '你想在哪里看极光？', details: '查看详细预报', nearby: '比较附近地点', back: '返回地图 ↑', title: '的详细预报', localTime: '当地时间：',
    nearbySummary: '看看周边哪里云更少', compare: '和其他地点对比', compareSummary: '最多同时比较三个地点', compareAdd: '添加对比地点',
    forecast: '全球预报', trendSummary: '过去与未来的 Kp 走势，以及较强的时段', stormSummary: '每天的磁暴等级与官方预警',
    live: '实时观测', cameras: '极光摄像头', camerasSummary: '加拿大、冰岛和新西兰的直播', solar: '实时太阳风', solarSummary: '风速与磁场方向，来自卫星测量', regional: '区域地磁监测', regionalSummary: '英国测站的每小时地磁活动',
    learn: '历史与入门', guide: '怎么看懂这些数据', guideSummary: '地图、Kp 和当地预报分别说明什么', history: '历史回看与核对', historySummary: '回看最近 7 天保存的城市预报', reportsSummary: '历年收集到的目击报告',
  },
  en: {
    night: 'Clouds and darkness for three nights', nightSummary: 'Cloud cover by hour, and when the sky is dark enough', now: 'What the current conditions are based on', nowSummary: 'Clouds, darkness, and aurora model readings nearby and far away', nights: 'Tonight and tomorrow night', areasSummary: 'The areas with the highest estimated activity', moreData: 'More data', moreDataSummary: 'Detailed forecast, nearby places, cameras, solar wind, history and more', ofPlace: 'Places', addThis: 'Add to comparison: ',
    search: 'Where do you want to see aurora?', details: 'View detailed forecast', nearby: 'Compare nearby places', back: 'Back to map ↑', title: 'Detailed forecast for ', localTime: 'Local time: ',
    nearbySummary: 'Find out where nearby has less cloud', compare: 'Compare with other places', compareSummary: 'Up to three places side by side', compareAdd: 'Add a place to compare',
    forecast: 'Global forecast', trendSummary: 'Past and upcoming Kp, and the stronger periods', stormSummary: 'Storm level for each day, and official warnings',
    live: 'Live observations', cameras: 'Aurora cameras', camerasSummary: 'Streams from Canada, Iceland and New Zealand', solar: 'Live solar wind', solarSummary: 'Speed and magnetic direction, measured by satellite', regional: 'Regional magnetic activity', regionalSummary: 'Hourly activity at a UK station',
    learn: 'History and basics', guide: 'How to read the data', guideSummary: 'What the map, Kp and local forecast each tell you', history: 'History and observation review', historySummary: 'City forecasts saved over the last 7 days', reportsSummary: 'Sightings collected year by year',
  },
}

export function LocationSearchPage({ busy, facts, error, onSelect, phone, panel, onPanel }: Props) {
  const { t, language } = useI18n()
  const auroraMap = useAuroraMapData()
  const [selectedActivityIndex, setSelectedActivityIndex] = useState<number | null>(null)
  const [comparisonPlaces, setComparisonPlaces] = useState<Location[]>([])
  const [comparisonLimit, setComparisonLimit] = useState(false)
  const [mapLocation, setMapLocation] = useState<Location | null>(null)
  const shownLocation = useLocalizedPlace(mapLocation)
  const activityPoints = useMemo(
    () => auroraMap.data?.status === 'CURRENT' ? strongestDistinctPoints(auroraMap.data.points) : [],
    [auroraMap.data],
  )
  const activityAreaNames = useActivityAreaNames(activityPoints, language)
  const hasLocationRequest = busy || Boolean(facts) || Boolean(error)
  const visibleFacts = !busy && !error && facts && (!mapLocation || facts.outlook.location.id === mapLocation.id) ? facts : null
  const c = text[language]
  function moveTo(id: string) {
    if (phone && id !== 'aurora-dashboard') { onPanel(id); return }
    onPanel(null)
    const target = document.getElementById(id)
    if (!target) return
    const title = target.querySelector<HTMLElement>('.page-section-title')
    ;(title ?? target).focus({ preventScroll: true })
    target.scrollIntoView({ behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' })
  }

  function showActivityArea(index: number) {
    setSelectedActivityIndex(index)
    onPanel(null)
    // Stacked on a phone, the map is out of view when an area is chosen.
    if (window.matchMedia('(max-width: 900px)').matches) document.querySelector('.map-column')?.scrollIntoView({ block: 'center' })
  }

  function selectLocation(location: Location) {
    setSelectedActivityIndex(null)
    // A new object also lets a repeated click recenter after manually panning.
    setMapLocation({ ...location })
    onSelect(location)
  }

  function addComparisonPlace(location: Location) {
    if (!comparisonPlaces.some(place => place.id === location.id)) {
      if (comparisonPlaces.length >= 3) {
        setComparisonLimit(true)
        return
      }
      setComparisonPlaces(previous => [...previous, location])
    }
    setComparisonLimit(false)
    moveTo('location-comparison')
  }

  const place = visibleFacts?.outlook.location
  const inComparison = Boolean(place && comparisonPlaces.some(item => item.id === place.id))
  const placeSections: DataSection[] = [
    ...(visibleFacts && place ? [
      { id: 'night-forecast', title: c.night, summary: tonightText(visibleFacts, language === 'zh') || c.nightSummary, content: <NightForecast key={place.id} facts={visibleFacts} /> },
      { id: 'current-conditions', title: c.now, summary: c.nowSummary, content: <CurrentConditions key={place.id} facts={visibleFacts} /> },
      { id: 'nearby-places', title: c.nearby, summary: c.nearbySummary, content: <NearbyComparison key={place.id} origin={place} onSelect={location => { selectLocation(location); moveTo('aurora-dashboard') }} /> },
    ] : []),
    { id: 'location-comparison', title: c.compare, summary: c.compareSummary, content: <>
      <LocationSearch busy={false} title={c.compareAdd} buttonLabel={t('compareButton')} onSelect={addComparisonPlace} />
      {phone && place && !inComparison && <button className="text-action" type="button" onClick={() => addComparisonPlace(place)}>{c.addThis}{shownLocation?.name ?? place.name}</button>}
      <PlaceComparison places={comparisonPlaces} limit={comparisonLimit} onSelect={location => {
        selectLocation(location)
        moveTo('aurora-dashboard')
      }} onRemove={id => {
        setComparisonPlaces(previous => previous.filter(item => item.id !== id))
        setComparisonLimit(false)
      }} />
    </> },
  ]
  const activityAreas = <CurrentActivityAreas points={activityPoints} areaNames={activityAreaNames} data={auroraMap.data} error={auroraMap.error} loading={auroraMap.loading} selectedIndex={selectedActivityIndex} onSelect={showActivityArea} />
  const generalGroups: DataGroup[] = [
    { title: c.forecast, sections: [
      { id: 'kp-trend', title: t('globalKpActivity'), summary: c.trendSummary, content: <LatestAuroraForecast /> },
      { id: 'storm-forecast', title: t('stormOutlookTitle'), summary: c.stormSummary, content: <NextAuroraStormForecast /> },
      ...(phone ? [{ id: 'activity-areas', title: t('currentAreasTitle'), summary: c.areasSummary, content: activityAreas }] : []),
    ] },
    { title: c.live, sections: [
      { id: 'aurora-cameras', title: c.cameras, summary: c.camerasSummary, content: <AuroraCameras /> },
      { id: 'solar-wind', title: c.solar, summary: c.solarSummary, content: <SolarWind /> },
      { id: 'regional-activity', title: c.regional, summary: c.regionalSummary, content: <RegionalActivity /> },
    ] },
    { title: c.learn, sections: [
      { id: 'saved-history', title: c.history, summary: c.historySummary, content: <ObservationHistory key={facts?.outlook.location.id ?? 'default'} facts={facts} /> },
      { id: 'yearly-reports', title: t('historicalReportsTitle'), summary: c.reportsSummary, content: <HistoricalReportsChart /> },
      { id: 'data-guide', title: c.guide, summary: c.guideSummary, content: <><ForecastGuide /><AuroraResources /></> },
    ] },
  ]
  const placeStatus = <>
    {busy && <p className="location-result-status" role="status">{t('loading')}</p>}
    {error && <p className="error location-result-status" role="alert">{localizeError(new Error(error), t)}</p>}
  </>

  return <>
    <section id="aurora-dashboard" tabIndex={-1} className="home-dashboard-grid" aria-label={t('mapAndSearch')}>
      <div className="map-sidebar">
        <div className="panel-card panel-search">
          <LocationSearch busy={busy} selectOnChoose title={c.search} onSelect={selectLocation} />
          <PopularPlaces onSelect={selectLocation} />
        </div>
        {phone && <div className={`panel-card${hasLocationRequest ? ' map-sidebar-location-panel' : ''}`}>
          <h2>{hasLocationRequest && shownLocation ? placeLabel(shownLocation) : c.nights}</h2>
          {placeStatus}
          {visibleFacts && <SourceNotice facts={visibleFacts} />}
          {!busy && !error && <NightsAhead facts={visibleFacts} />}
          {visibleFacts && <button className="text-action" type="button" onClick={() => moveTo('night-forecast')}>{c.details} ›</button>}
        </div>}
        {!phone && hasLocationRequest && <div className="panel-card map-sidebar-location-panel">
          {shownLocation && <h2>{placeLabel(shownLocation)}</h2>}
          {placeStatus}
          {visibleFacts && <>
            <ViewingConditionsSummary facts={visibleFacts} compact />
            <div className="location-summary-actions">
              <button className="primary-action" type="button" onClick={() => moveTo('night-forecast')}>{c.details}</button>
              <button className="text-action" type="button" onClick={() => moveTo('nearby-places')}>{c.nearby}</button>
              <button className="text-action" type="button" disabled={inComparison} onClick={() => addComparisonPlace(visibleFacts.outlook.location)}>{t(inComparison ? 'compareAdded' : 'compareButton')}</button>
            </div>
            {comparisonLimit && <p role="status">{t('compareLimit')}</p>}
          </>}
        </div>}
        <div className="panel-card"><StormActivityAlert /></div>
      </div>
      <div className="map-column">
        <Suspense fallback={<div className="aurora-map-loading-placeholder" role="status">{t('loading')}</div>}>
          <AuroraMap data={auroraMap.data} forecastError={auroraMap.error} forecastLoading={auroraMap.loading} activityPoints={activityPoints} activityAreaNames={activityAreaNames} selectedActivityIndex={selectedActivityIndex} onSelectActivity={setSelectedActivityIndex} selectedLocation={mapLocation} />
        </Suspense>
        {!phone && <div className="panel-card map-areas">
          <h2>{t('currentAreasTitle')}</h2>
          {activityAreas}
        </div>}
      </div>
    </section>
    {phone && <>
      <button className="more-data-button" type="button" aria-haspopup="dialog" onClick={() => onPanel('menu')}><strong>{c.moreData}</strong><span>{c.moreDataSummary}</span></button>
      <DataPanel view={panel} onChange={onPanel} groups={[{ title: visibleFacts && shownLocation ? shownLocation.name : c.ofPlace, sections: placeSections }, ...generalGroups]} />
    </>}
    {!phone && (visibleFacts || busy || comparisonPlaces.length > 0) && <section id="location-details" tabIndex={-1} className="place-details" aria-labelledby="location-details-title">
      <header className="place-details-heading">
        <div>
          <h2 id="location-details-title">{shownLocation ? language === 'zh' ? `${shownLocation.name}${c.title}` : `${c.title}${shownLocation.name}` : t('localOutlook')}<InfoHint>{t(facts?.outlook.ruleStatus === 'VALIDATED' ? 'rulesValidated' : 'rulesNotValidatedShort')}</InfoHint></h2>
          {shownLocation && <p>{c.localTime}{timezoneLabel(shownLocation.timezone, language)}</p>}
        </div>
        <button className="text-action" type="button" onClick={() => moveTo('aurora-dashboard')}>{c.back}</button>
      </header>
      {busy && <p role="status">{t('loading')}</p>}
      {visibleFacts && <SourceNotice facts={visibleFacts} />}
      {placeSections.map(section => <PageSection key={section.id} {...section} />)}
    </section>}
    {!phone && generalGroups.map(group => <section className="section-group" key={group.title} aria-label={group.title}>
      <h2>{group.title}</h2>
      {group.sections.map(section => <PageSection key={section.id} {...section} />)}
    </section>)}
  </>
}

function ForecastGuide() {
  const { t } = useI18n()
  const items = [
    ['guideMapTitle', 'guideMapCopy'],
    ['guideKpTitle', 'guideKpCopy'],
    ['guideLocalTitle', 'guideLocalCopy'],
  ] as const

  return <section className="forecast-guide" aria-label={t('forecastGuideTitle')}>
    <p className="forecast-guide-intro">{t('forecastGuideIntro')}</p>
    <ol className="forecast-guide-list">
      {items.map(([title, copy], index) => <li key={title}>
        <span className="forecast-guide-number" aria-hidden="true">0{index + 1}</span>
        <div><h3>{t(title)}</h3><p>{t(copy)}</p></div>
      </li>)}
    </ol>
  </section>
}
