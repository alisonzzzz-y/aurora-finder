import { PopularPlaces } from '../components/location/PopularPlaces'
import { NearbyComparison } from '../components/location/NearbyComparison'
import { StormActivityAlert } from '../components/aurora/StormActivityAlert'
import { ViewingConditionsSummary } from '../components/outlook/ViewingConditionsSummary'
import { AuroraCameras, ObservationHistory, RegionalActivity, SolarWind } from '../components/monitoring/MonitoringSections'
import { InfoHint } from '../components/InfoHint'
import { Disclosure } from '../components/Disclosure'
import { PlaceComparison } from '../components/location/PlaceComparison'
import { LocationSearch } from '../components/location/LocationSearch'
import { LocalOutlookDashboard } from '../components/outlook/LocalOutlookDashboard'
import { LatestAuroraForecast } from '../components/aurora/LatestAuroraForecast'
import { CurrentActivityAreas } from '../components/aurora/CurrentActivityAreas'
import { HistoricalReportsChart } from '../components/aurora/HistoricalReportsChart'
import { NextAuroraStormForecast } from '../components/aurora/NextAuroraStormForecast'
import { AuroraResources } from '../components/aurora/AuroraResources'
import type { Location } from '../types/location'
import type { ObservationFacts } from '../types/observationFacts'
import { localizeError, useI18n } from '../i18n'
import { useAuroraMapData } from '../hooks/useAuroraMapData'
import { lazy, Suspense, useMemo, useState, type ReactNode } from 'react'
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
}

const text = {
  zh: {
    search: '你想在哪里看极光？', details: '查看详细预报', nearby: '比较附近地点', back: '返回地图 ↑', title: '的详细预报', localTime: '当地时间：',
    nearbySummary: '看看周边哪里云更少', compare: '和其他地点对比', compareSummary: '最多同时比较三个地点', compareAdd: '添加对比地点', more: '更多信息', moreHint: '点开标题查看',
    forecast: '预报', trendSummary: '过去与未来的 Kp 走势，以及较强的时段', stormSummary: '每天的磁暴等级与官方预警',
    live: '实时观测', cameras: '极光摄像头', camerasSummary: '加拿大、冰岛和新西兰的直播', solar: '实时太阳风', solarSummary: '风速与磁场方向，来自卫星测量', regional: '区域地磁监测', regionalSummary: '英国测站的每小时地磁活动',
    learn: '历史与入门', guide: '怎么看懂这些数据', guideSummary: '地图、Kp 和当地预报分别说明什么', history: '历史回看与核对', historySummary: '回看最近 7 天保存的城市预报', reportsSummary: '历年收集到的目击报告',
  },
  en: {
    search: 'Where do you want to see aurora?', details: 'View detailed forecast', nearby: 'Compare nearby places', back: 'Back to map ↑', title: 'Detailed forecast for ', localTime: 'Local time: ',
    nearbySummary: 'Find out where nearby has less cloud', compare: 'Compare with other places', compareSummary: 'Up to three places side by side', compareAdd: 'Add a place to compare', more: 'More information', moreHint: 'Select a title to open it',
    forecast: 'Forecast', trendSummary: 'Past and upcoming Kp, and the stronger periods', stormSummary: 'Storm level for each day, and official warnings',
    live: 'Live observations', cameras: 'Aurora cameras', camerasSummary: 'Streams from Canada, Iceland and New Zealand', solar: 'Live solar wind', solarSummary: 'Speed and magnetic direction, measured by satellite', regional: 'Regional magnetic activity', regionalSummary: 'Hourly activity at a UK station',
    learn: 'History and basics', guide: 'How to read the data', guideSummary: 'What the map, Kp and local forecast each tell you', history: 'History and observation review', historySummary: 'City forecasts saved over the last 7 days', reportsSummary: 'Sightings collected year by year',
  },
}

export function LocationSearchPage({ busy, facts, error, onSelect }: Props) {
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
  /** Goes to a part of the page. A closed section is opened first. */
  function moveTo(id: string) {
    const target = document.getElementById(id)
    if (!target) return
    const scroll = () => target.scrollIntoView({ behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' })
    if (target instanceof HTMLDetailsElement) {
      // The content is added just after opening. Until then the page may be too short to scroll far enough.
      const wait = target.open ? 0 : 60
      target.open = true
      target.querySelector('summary')?.focus({ preventScroll: true })
      window.setTimeout(scroll, wait)
    } else {
      target.focus({ preventScroll: true })
      scroll()
    }
  }

  function showActivityArea(index: number) {
    setSelectedActivityIndex(index)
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

  return <>
    <section id="aurora-dashboard" tabIndex={-1} className="home-dashboard-grid" aria-label={t('mapAndSearch')}>
      <div className="map-sidebar">
        <div className="panel-card panel-search">
          <LocationSearch busy={busy} selectOnChoose title={c.search} onSelect={selectLocation} />
          <PopularPlaces onSelect={selectLocation} />
        </div>
        {hasLocationRequest && <div className="panel-card map-sidebar-location-panel">
          {shownLocation && <h2>{placeLabel(shownLocation)}</h2>}
          {busy && <p className="location-result-status" role="status">{t('loading')}</p>}
          {error && <p className="error location-result-status" role="alert">{localizeError(new Error(error), t)}</p>}
          {visibleFacts && <>
            <ViewingConditionsSummary facts={visibleFacts} compact />
            <div className="location-summary-actions">
              <button className="primary-action" type="button" onClick={() => moveTo('night-forecast')}>{c.details}</button>
              <button className="text-action" type="button" onClick={() => moveTo('nearby-places')}>{c.nearby}</button>
              <button className="text-action" type="button" disabled={comparisonPlaces.some(place => place.id === visibleFacts.outlook.location.id)} onClick={() => addComparisonPlace(visibleFacts.outlook.location)}>{t(comparisonPlaces.some(place => place.id === visibleFacts.outlook.location.id) ? 'compareAdded' : 'compareButton')}</button>
            </div>
            {comparisonLimit && <p role="status">{t('compareLimit')}</p>}
          </>}
        </div>}
        <div className="panel-card">
          <StormActivityAlert>
            <details className="panel-details"><summary>{t('currentAreasTitle')}</summary>
              <CurrentActivityAreas points={activityPoints} areaNames={activityAreaNames} data={auroraMap.data} error={auroraMap.error} loading={auroraMap.loading} selectedIndex={selectedActivityIndex} onSelect={showActivityArea} />
            </details>
          </StormActivityAlert>
        </div>
      </div>
      <div className="map-column">
        <Suspense fallback={<div className="aurora-map-loading-placeholder" role="status">{t('loading')}</div>}>
          <AuroraMap data={auroraMap.data} forecastError={auroraMap.error} forecastLoading={auroraMap.loading} activityPoints={activityPoints} activityAreaNames={activityAreaNames} selectedActivityIndex={selectedActivityIndex} onSelectActivity={setSelectedActivityIndex} selectedLocation={mapLocation} />
        </Suspense>
      </div>
    </section>
    {(visibleFacts || busy || comparisonPlaces.length > 0) && <section id="location-details" tabIndex={-1} className="place-details" aria-labelledby="location-details-title">
      <header className="place-details-heading">
        <div>
          <h2 id="location-details-title">{shownLocation ? language === 'zh' ? `${shownLocation.name}${c.title}` : `${c.title}${shownLocation.name}` : t('localOutlook')}<InfoHint>{t(facts?.outlook.ruleStatus === 'VALIDATED' ? 'rulesValidated' : 'rulesNotValidatedShort')}</InfoHint></h2>
          {shownLocation && <p>{c.localTime}{timezoneLabel(shownLocation.timezone, language)}</p>}
        </div>
        <button className="text-action" type="button" onClick={() => moveTo('aurora-dashboard')}>{c.back}</button>
      </header>
      <div className="disclosure-list">
        {busy && <p role="status">{t('loading')}</p>}
        {visibleFacts && <LocalOutlookDashboard key={`outlook-${visibleFacts.outlook.location.id}`} facts={visibleFacts} />}
        {visibleFacts && <Disclosure key={`nearby-${visibleFacts.outlook.location.id}`} id="nearby-places" title={c.nearby} summary={c.nearbySummary}>
          <NearbyComparison origin={visibleFacts.outlook.location} onSelect={location => { selectLocation(location); moveTo('aurora-dashboard') }} />
        </Disclosure>}
        <Disclosure key="comparison" id="location-comparison" title={c.compare} summary={c.compareSummary}>
          <LocationSearch busy={false} title={c.compareAdd} buttonLabel={t('compareButton')} onSelect={addComparisonPlace} />
          <PlaceComparison places={comparisonPlaces} limit={comparisonLimit} onSelect={location => {
            selectLocation(location)
            moveTo('aurora-dashboard')
          }} onRemove={id => {
            setComparisonPlaces(previous => previous.filter(place => place.id !== id))
            setComparisonLimit(false)
          }} />
        </Disclosure>
      </div>
    </section>}
    <section className="more-information" aria-labelledby="more-information-title">
      <header><h2 id="more-information-title">{c.more}</h2><p>{c.moreHint}</p></header>
      <SectionGroup title={c.forecast}>
        <Disclosure title={t('globalKpActivity')} summary={c.trendSummary}><LatestAuroraForecast /></Disclosure>
        <Disclosure title={t('stormOutlookTitle')} summary={c.stormSummary}><NextAuroraStormForecast /></Disclosure>
      </SectionGroup>
      <SectionGroup title={c.live}>
        <Disclosure title={c.cameras} summary={c.camerasSummary} unmountOnClose><AuroraCameras /></Disclosure>
        <Disclosure title={c.solar} summary={c.solarSummary}><SolarWind /></Disclosure>
        <Disclosure title={c.regional} summary={c.regionalSummary}><RegionalActivity /></Disclosure>
      </SectionGroup>
      <SectionGroup title={c.learn}>
        <Disclosure title={c.guide} summary={c.guideSummary}><ForecastGuide /><AuroraResources /></Disclosure>
        <Disclosure title={c.history} summary={c.historySummary}><ObservationHistory key={facts?.outlook.location.id ?? 'default'} facts={facts} /></Disclosure>
        <Disclosure title={t('historicalReportsTitle')} summary={c.reportsSummary}><HistoricalReportsChart /></Disclosure>
      </SectionGroup>
    </section>
  </>
}

function SectionGroup({ title, children }: { title: string; children: ReactNode }) {
  return <div className="section-group" role="group" aria-label={title}>
    <p className="section-group-title">{title}</p>
    <div className="disclosure-list">{children}</div>
  </div>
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
