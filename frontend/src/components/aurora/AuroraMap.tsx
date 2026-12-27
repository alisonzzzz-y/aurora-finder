import { useEffect, useMemo, useRef, useState } from 'react'
import { AttributionControl, Map as MapLibreMap, NavigationControl, Popup, setWorkerUrl, type GeoJSONSource, type MapEventType, type SymbolLayerSpecification } from 'maplibre-gl'
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url'
import type { FeatureCollection, Point } from 'geojson'
import type { AuroraMapData, AuroraMapPoint } from '../../types/auroraMap'
import { activityCoordinates, activityPointKey } from './activityAreaNames'
import type { Location } from '../../types/location'
import { localizeError, useI18n } from '../../i18n'
import 'maplibre-gl/dist/maplibre-gl.css'
import './AuroraMap.css'
import { placeLabel, timezoneLabel } from '../location/placeLabel'
import { useLocalizedPlace } from '../../hooks/useLocalizedPlace'
import { InfoHint } from '../InfoHint'

setWorkerUrl(workerUrl)

// Web Mercator draws one degree of latitude 1/cos(latitude) times taller than at the equator.
function latitudeStretch(latitude: number) {
  return 1 / Math.cos(Math.min(Math.abs(latitude), 85) * Math.PI / 180)
}

function asGeoJson(data: AuroraMapData): FeatureCollection<Point, { auroraValue: number; latitudeStretch: number }> {
  const forecastDeadline = Date.parse(data.forecastTime)
  const forecastIsCurrent = data.status === 'CURRENT'
    && Number.isFinite(forecastDeadline)
    && Date.now() <= forecastDeadline
  return {
    type: 'FeatureCollection',
    features: (forecastIsCurrent ? data.points : []).map(point => ({
      type: 'Feature',
      geometry: { type: 'Point', coordinates: [point.longitude, point.latitude] },
      properties: { auroraValue: point.auroraValue, latitudeStretch: latitudeStretch(point.latitude) },
    })),
  }
}

// MapLibre's heatmap kernel is a Gaussian with sigma = radius / 3. A radius of 2.5px at zoom 0 (512px spans
// 360 degrees) gives sigma ~0.6 of the north-south grid spacing, enough to blend rows without stripes, and the
// 2x-per-zoom curve keeps that at every zoom. Rows sit 1/cos(latitude) further apart than columns, so each
// point's weight is divided by that stretch to keep the summed density, and the colour, independent of latitude.
const heatmapRadiusAtZoom0 = 2.5
const mapMaxZoom = 8
// A radius this wide reaches past the neighbouring tile when zoomed in. MapLibre only draws points from tiles it has
// loaded, so low-zoom tiles keep the points just off screen in the sum and the colour does not change while panning.
const auroraSourceMaxZoom = 5

type LabelField = NonNullable<SymbolLayerSpecification['layout']>['text-field']
const appLayerIds = new Set(['selected-location-label', 'strong-activity-labels'])

// Reads the style's name labels so they can be swapped for Chinese and restored for English.
function basemapNameLabels(instance: MapLibreMap) {
  const labels = new Map<string, LabelField>()
  for (const layer of instance.getStyle()?.layers ?? []) {
    if (layer.type !== 'symbol' || appLayerIds.has(layer.id)) continue
    const field = layer.layout?.['text-field']
    if (field && JSON.stringify(field).includes('name')) labels.set(layer.id, field)
  }
  return labels
}

function applyBasemapLanguage(instance: MapLibreMap, labels: Map<string, LabelField>, language: 'zh' | 'en') {
  for (const [layerId, field] of labels) {
    if (!instance.getLayer(layerId)) continue
    instance.setLayoutProperty(layerId, 'text-field', language === 'zh'
      ? ['coalesce', ['get', 'name:zh-Hans'], ['get', 'name:zh'], ['get', 'name:en'], ['get', 'name']]
      : field)
  }
}

// MapLibre writes these strings once when the map is built, and the language can change after that.
function applyControlLanguage(instance: MapLibreMap, t: ReturnType<typeof useI18n>['t']) {
  const root = instance.getContainer()
  const setText = (selector: string, text: string) => {
    const element = root.querySelector(selector)
    if (element) element.textContent = text
  }
  const setTitle = (selector: string, text: string) => {
    const element = root.querySelector(selector)
    element?.setAttribute('title', text)
    element?.setAttribute('aria-label', text)
  }
  setText('.maplibregl-desktop-message', t(navigator.userAgent.includes('Mac') ? 'mapGestureHintMac' : 'mapGestureHintWindows'))
  setText('.maplibregl-mobile-message', t('mapGestureHintTouch'))
  setTitle('.maplibregl-ctrl-zoom-in', t('mapZoomIn'))
  setTitle('.maplibregl-ctrl-zoom-out', t('mapZoomOut'))
  setTitle('.maplibregl-ctrl-attrib-button', t('mapAttributionToggle'))
  root.querySelector('.maplibregl-canvas')?.setAttribute('aria-label', t('mapCanvasLabel'))
}

function formatUtc(instant: string, locale: string, unavailable: string) {
  const date = new Date(instant)
  if (!Number.isFinite(date.getTime())) return unavailable
  return `${new Intl.DateTimeFormat(locale, {
    dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC',
  }).format(date)} UTC`
}

function shortUtc(instant: string, locale: string, unavailable: string) {
  const date = new Date(instant)
  if (!Number.isFinite(date.getTime())) return unavailable
  return `${new Intl.DateTimeFormat(locale, {
    month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: 'UTC',
  }).format(date)} UTC`
}

function asSelectedLocationGeoJson(location: Location | null): FeatureCollection<Point, { name: string; timezone: string }> {
  return {
    type: 'FeatureCollection',
    features: location ? [{
      type: 'Feature',
      geometry: { type: 'Point', coordinates: [location.longitude, location.latitude] },
      properties: { name: placeLabel(location), timezone: location.timezone },
    }] : [],
  }
}

function asActivityGeoJson(points: AuroraMapPoint[]): FeatureCollection<Point, { index: number; auroraValue: number }> {
  return {
    type: 'FeatureCollection',
    features: points.map((point, index) => ({
      type: 'Feature',
      geometry: { type: 'Point', coordinates: [point.longitude, point.latitude] },
      properties: { index, auroraValue: point.auroraValue },
    })),
  }
}

function createActivityPopup(number: number, value: number, pointLabel: string, signalLabel: string, coordinates: string) {
  const content = document.createElement('div')
  const title = document.createElement('strong')
  title.textContent = `${number}. ${pointLabel}`
  title.title = coordinates
  const signal = document.createElement('div')
  signal.textContent = `${signalLabel}: ${value}`
  content.append(title, signal)
  return content
}

type Props = {
  data: AuroraMapData | null
  forecastError: string
  forecastLoading: boolean
  activityPoints: AuroraMapPoint[]
  activityAreaNames: Record<string, string>
  selectedActivityIndex: number | null
  onSelectActivity: (index: number) => void
  selectedLocation?: Location | null
}

const baseMaps = [
  // The v4 styles use tiles that carry name:zh-Hans. The older dataviz-dark only has name:zh, mostly Traditional.
  { id: 'dataviz-v4-dark', label: 'mapStyleDark' },
  { id: 'streets-v4', label: 'mapStyleStreets' },
  { id: 'hybrid-v4', label: 'mapStyleSatellite' },
] as const
const initialBaseMapId = baseMaps[0].id

export function AuroraMap({ data, forecastError, forecastLoading, activityPoints, activityAreaNames, selectedActivityIndex, onSelectActivity, selectedLocation = null }: Props) {
  const { language, t } = useI18n()
  const locale = language === 'zh' ? 'zh-CN' : 'en'
  const mapTilerKey = import.meta.env.VITE_MAPTILER_KEY?.trim()
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<MapLibreMap | null>(null)
  const dataRef = useRef<AuroraMapData | null>(null)
  const activityPointsRef = useRef(activityPoints)
  const activityAreaNamesRef = useRef(activityAreaNames)
  const shownLocation = useLocalizedPlace(selectedLocation ?? null)
  const selectedLocationRef = useRef(shownLocation)
  const activityPopup = useRef<Popup | null>(null)
  const selectActivityRef = useRef(onSelectActivity)
  const translateRef = useRef(t)
  const languageRef = useRef(language)
  const basemapLabels = useRef(new Map<string, LabelField>())
  const [tilesReady, setTilesReady] = useState(false)
  const [mapError, setMapError] = useState('')
  const [baseMapId, setBaseMapId] = useState<(typeof baseMaps)[number]['id']>(initialBaseMapId)
  const geoJson = useMemo(() => data ? asGeoJson(data) : null, [data])
  const error = !mapTilerKey
    ? 'Add VITE_MAPTILER_KEY to frontend/.env.local to load the map.'
    : mapError || forecastError
  const loading = Boolean(mapTilerKey) && (!tilesReady || forecastLoading) && !error

  useEffect(() => {
    dataRef.current = data
  }, [data])

  useEffect(() => {
    activityPointsRef.current = activityPoints
  }, [activityPoints])

  useEffect(() => {
    activityAreaNamesRef.current = activityAreaNames
    if (selectedActivityIndex === null || !activityPopup.current?.isOpen()) return
    const point = activityPointsRef.current[selectedActivityIndex]
    if (point) activityPopup.current.setDOMContent(createActivityPopup(selectedActivityIndex + 1, point.auroraValue, activityAreaNames[activityPointKey(point)] || t('modelGridPoint'), t('activityValue'), activityCoordinates(point)))
  }, [activityAreaNames, selectedActivityIndex, t])

  useEffect(() => {
    selectedLocationRef.current = shownLocation
  }, [shownLocation])

  useEffect(() => {
    selectActivityRef.current = onSelectActivity
  }, [onSelectActivity])

  useEffect(() => {
    translateRef.current = t
  }, [t])

  useEffect(() => {
    if (!mapTilerKey) {
      return
    }
    if (!container.current) return

    const instance = new MapLibreMap({
      container: container.current,
      style: `https://api.maptiler.com/maps/${initialBaseMapId}/style.json?key=${encodeURIComponent(mapTilerKey)}`,
      center: selectedLocationRef.current ? [selectedLocationRef.current.longitude, selectedLocationRef.current.latitude] : [0, 62],
      zoom: selectedLocationRef.current ? 3.2 : 1.15,
      minZoom: 0.6,
      maxZoom: mapMaxZoom,
      attributionControl: false,
      scrollZoom: false,
      cooperativeGestures: true,
    })
    map.current = instance
    instance.addControl(new NavigationControl({ showCompass: false }), 'top-right')
    instance.addControl(new AttributionControl({ compact: false }), 'bottom-right')

    let keyRejected = false
    let initialStyleLoaded = false
    const installAuroraLayer = () => {
      basemapLabels.current = basemapNameLabels(instance)
      applyBasemapLanguage(instance, basemapLabels.current, languageRef.current)
      const sourceData = dataRef.current ? asGeoJson(dataRef.current) : asGeoJson({
        status: 'CURRENT', observationTime: '', forecastTime: '', retrievedAt: '', source: '', points: [],
      })
      if (!instance.getSource('ovation-grid')) {
        instance.addSource('ovation-grid', { type: 'geojson', data: sourceData, maxzoom: auroraSourceMaxZoom })
      }
      if (!instance.getLayer('ovation-heatmap')) {
        instance.addLayer({
          id: 'ovation-heatmap',
          type: 'heatmap',
          source: 'ovation-grid',
          paint: {
            'heatmap-weight': ['/',
              ['interpolate', ['linear'], ['get', 'auroraValue'], 0, 0, 25, 0.35, 100, 1],
              ['get', 'latitudeStretch'],
            ],
            // Matches the colours the previous fixed radius gave around 60 degrees at the default zoom.
            'heatmap-intensity': 1.35,
            'heatmap-radius': ['interpolate', ['exponential', 2], ['zoom'],
              0, ['*', heatmapRadiusAtZoom0, ['get', 'latitudeStretch']],
              mapMaxZoom, ['*', heatmapRadiusAtZoom0 * 2 ** mapMaxZoom, ['get', 'latitudeStretch']],
            ],
            'heatmap-opacity': 0.82,
            'heatmap-color': ['interpolate', ['linear'], ['heatmap-density'],
              0, 'rgba(32, 210, 157, 0)',
              0.18, 'rgba(32, 210, 157, 0.34)',
              0.42, 'rgba(73, 235, 174, 0.72)',
              0.68, 'rgba(225, 234, 107, 0.85)',
              1, 'rgba(255, 135, 94, 0.92)',
            ],
          },
        })
      }
      if (!instance.getLayer('ovation-points')) {
        instance.addLayer({
          id: 'ovation-points',
          type: 'circle',
          source: 'ovation-grid',
          minzoom: 5,
          paint: {
            'circle-radius': ['interpolate', ['linear'], ['zoom'], 5, 2, 8, 5],
            'circle-color': ['interpolate', ['linear'], ['get', 'auroraValue'],
              1, '#20d29d', 25, '#49ebae', 60, '#e1ea6b', 100, '#ff875e',
            ],
            'circle-opacity': 0.8,
            'circle-blur': 0.35,
          },
        })
      }
      if (!instance.getSource('strong-activity-points')) {
        instance.addSource('strong-activity-points', { type: 'geojson', data: asActivityGeoJson(activityPointsRef.current) })
      }
      if (!instance.getSource('selected-location')) {
        instance.addSource('selected-location', { type: 'geojson', data: asSelectedLocationGeoJson(selectedLocationRef.current) })
      }
      if (!instance.getLayer('selected-location-circle')) {
        instance.addLayer({
          id: 'selected-location-circle',
          type: 'circle',
          source: 'selected-location',
          paint: {
            'circle-radius': 9,
            'circle-color': '#d8c5ff',
            'circle-stroke-color': '#241d31',
            'circle-stroke-width': 3,
          },
        })
      }
      if (!instance.getLayer('selected-location-label')) {
        instance.addLayer({
          id: 'selected-location-label',
          type: 'symbol',
          source: 'selected-location',
          layout: {
            'text-field': ['get', 'name'],
            'text-size': 13,
            'text-font': ['Open Sans Bold'],
            'text-offset': [0, 1.5],
            'text-allow-overlap': true,
          },
          paint: {
            'text-color': '#f4edff',
            'text-halo-color': '#241d31',
            'text-halo-width': 1.5,
          },
        })
      }
      if (!instance.getLayer('strong-activity-circles')) {
        instance.addLayer({
          id: 'strong-activity-circles',
          type: 'circle',
          source: 'strong-activity-points',
          paint: {
            'circle-radius': 10,
            'circle-color': '#a889ef',
            'circle-stroke-color': '#17131f',
            'circle-stroke-width': 2,
          },
        })
      }
      if (!instance.getLayer('strong-activity-labels')) {
        instance.addLayer({
          id: 'strong-activity-labels',
          type: 'symbol',
          source: 'strong-activity-points',
          layout: {
            'text-field': ['to-string', ['+', ['get', 'index'], 1]],
            'text-size': 12,
            'text-font': ['Open Sans Bold'],
            'text-allow-overlap': true,
          },
          paint: { 'text-color': '#17131f' },
        })
      }
    }
    const loadTimeout = window.setTimeout(() => {
      if (!keyRejected) {
        setMapError('The map could not finish loading. Reload the page to try again.')
      }
    }, 20_000)
    instance.once('load', () => {
      initialStyleLoaded = true
      window.clearTimeout(loadTimeout)
      setMapError('')
      installAuroraLayer()
      instance.on('click', 'strong-activity-circles', event => {
        const feature = event.features?.[0]
        const coordinates = feature?.geometry.type === 'Point' ? feature.geometry.coordinates : null
        const properties = feature?.properties as { index?: number; auroraValue?: number } | undefined
        if (!coordinates || properties?.index === undefined) return
        activityPopup.current?.remove()
        selectActivityRef.current(properties.index)
        activityPopup.current = new Popup({ closeButton: true, closeOnClick: true })
          .setLngLat(coordinates as [number, number])
          .setDOMContent(createActivityPopup(properties.index + 1, properties.auroraValue ?? 0, activityAreaNamesRef.current[activityPointKey({ longitude: coordinates[0], latitude: coordinates[1] })] || translateRef.current('modelGridPoint'), translateRef.current('activityValue'), activityCoordinates({ longitude: coordinates[0], latitude: coordinates[1] })))
          .addTo(instance)
      })
      instance.on('click', 'selected-location-circle', event => {
        const feature = event.features?.[0]
        const coordinates = feature?.geometry.type === 'Point' ? feature.geometry.coordinates : null
        const properties = feature?.properties as { name?: string; timezone?: string } | undefined
        if (!coordinates || !properties) return
        const content = document.createElement('div')
        const name = document.createElement('strong')
        name.textContent = properties.name ?? translateRef.current('selectedPlaceLabel')
        const timezone = document.createElement('div')
        timezone.textContent = properties.timezone ? timezoneLabel(properties.timezone, languageRef.current) : ''
        content.append(name, timezone)
        new Popup({ closeButton: true, closeOnClick: true })
          .setLngLat(coordinates as [number, number])
          .setDOMContent(content)
          .addTo(instance)
      })
      instance.on('mouseenter', 'selected-location-circle', () => { instance.getCanvas().style.cursor = 'pointer' })
      instance.on('mouseleave', 'selected-location-circle', () => { instance.getCanvas().style.cursor = '' })
      instance.on('mouseenter', 'strong-activity-circles', () => { instance.getCanvas().style.cursor = 'pointer' })
      instance.on('mouseleave', 'strong-activity-circles', () => { instance.getCanvas().style.cursor = '' })
      setTilesReady(true)
    })
    instance.on('style.load', () => {
      if (!initialStyleLoaded) return
      installAuroraLayer()
      instance.once('idle', () => {
        setMapError('')
        setTilesReady(true)
      })
    })
    instance.on('error', (event: MapEventType['error']) => {
      if (event.error.message.toLowerCase().includes('401')
          || event.error.message.toLowerCase().includes('403')) {
        keyRejected = true
        setMapError('MapTiler rejected this key. Check its allowed website origins and usage quota.')
      } else if (!instance.loaded() && !keyRejected) {
        setMapError('The base map could not load. Reload the page to try again.')
      }
    })
    return () => {
      window.clearTimeout(loadTimeout)
      instance.remove()
      activityPopup.current?.remove()
      activityPopup.current = null
      map.current = null
    }
  }, [mapTilerKey])

  useEffect(() => {
    languageRef.current = language
    const instance = map.current
    if (!instance) return
    applyControlLanguage(instance, t)
    applyBasemapLanguage(instance, basemapLabels.current, language)
  }, [language, t])

  function changeBaseMap(baseMap: (typeof baseMaps)[number]['id']) {
    setBaseMapId(baseMap)
    if (!map.current || !mapTilerKey || baseMap === baseMapId) return
    setTilesReady(false)
    map.current.setStyle(`https://api.maptiler.com/maps/${baseMap}/style.json?key=${encodeURIComponent(mapTilerKey)}`)
  }

  useEffect(() => {
    const instance = map.current
    if (selectedLocation && instance) {
      instance.flyTo({
        center: [selectedLocation.longitude, selectedLocation.latitude],
        zoom: Math.max(instance.getZoom(), 3.2),
        duration: 1500,
      })
    }
  }, [selectedLocation])

  // Separate from the move above, so a name arriving later does not fly the map again.
  useEffect(() => {
    const source = map.current?.getSource('selected-location') as GeoJSONSource | undefined
    source?.setData(asSelectedLocationGeoJson(shownLocation))
  }, [shownLocation])

  useEffect(() => {
    const instance = map.current
    const source = instance?.getSource('ovation-grid') as GeoJSONSource | undefined
    if (source) source.setData(geoJson ?? { type: 'FeatureCollection', features: [] })
  }, [geoJson])

  useEffect(() => {
    const instance = map.current
    if (!tilesReady || !instance?.getStyle()) return
    const source = instance.getSource('strong-activity-points') as GeoJSONSource | undefined
    source?.setData(asActivityGeoJson(activityPoints))
    if (instance.getLayer('strong-activity-circles')) {
      instance.setPaintProperty('strong-activity-circles', 'circle-radius', ['case', ['==', ['get', 'index'], selectedActivityIndex ?? -1], 12, 10])
    }
    activityPopup.current?.remove()
    activityPopup.current = null
    if (selectedActivityIndex !== null) {
      const point = activityPoints[selectedActivityIndex]
      if (!point) return
      instance.easeTo({ center: [point.longitude, point.latitude], zoom: Math.max(instance.getZoom(), 2.2), duration: 1500 })
      activityPopup.current = new Popup({ closeButton: true, closeOnClick: true })
        .setLngLat([point.longitude, point.latitude])
        .setDOMContent(createActivityPopup(selectedActivityIndex + 1, point.auroraValue, activityAreaNamesRef.current[activityPointKey(point)] || t('modelGridPoint'), t('activityValue'), activityCoordinates(point)))
        .addTo(instance)
    }
  }, [activityPoints, selectedActivityIndex, t, tilesReady])

  const mapLabel = shownLocation
    ? `${t('mapAria')}: ${placeLabel(shownLocation)}`
    : t('mapAria')

  return <section className="aurora-map-panel" aria-label={mapLabel}>
    <div className="aurora-map-canvas" ref={container} />
    <label className="map-style-picker">
      <span className="sr-only">{t('mapStyleLabel')}</span>
      <select value={baseMapId} onChange={event => changeBaseMap(event.target.value as (typeof baseMaps)[number]['id'])} disabled={!tilesReady || !mapTilerKey || Boolean(mapError)}>
        {baseMaps.map(baseMap => <option key={baseMap.id} value={baseMap.id}>{t(baseMap.label)}</option>)}
      </select>
    </label>
    {(loading || error) && <div className="map-message" role={error ? 'alert' : 'status'}>
      {loading ? t('loading') : localizeError(new Error(error), t)}
    </div>}
    {!loading && !error && data?.status === 'EXPIRED' && <div className="map-message" role="status">{t('mapForecastExpired')}</div>}
    <div className="map-key" aria-label={t('relativeModelValue')}>
      <span>{t('modelSignal')}</span><div className="map-key-gradient" /><div className="map-key-labels"><span>{t('lower')}</span><span>{t('higher')}</span></div>
    </div>
    <a className="maptiler-logo" href="https://www.maptiler.com/" target="_blank" rel="noreferrer" aria-label={t('mapLogoLink')}>
      <img src="https://api.maptiler.com/resources/logo.svg" alt="MapTiler" width="92" height="20" />
    </a>
    <div className="map-credit"><a href={data?.source ?? 'https://www.swpc.noaa.gov/products/aurora-30-minute-forecast'} target="_blank" rel="noreferrer">{language === 'zh' ? '美国太空天气预报数据' : 'U.S. space weather forecast'} ↗</a></div>
    {data && <div className="map-timestamps">{t('forecastValid')} {shortUtc(data.forecastTime, locale, t('timeUnavailable'))}<InfoHint>
      <p>{t('mapScopeNote')}</p>
      <p>{t('forecastValid')}: {formatUtc(data.forecastTime, locale, t('timeUnavailable'))}</p>
      <p>{t('observed')}: {formatUtc(data.observationTime, locale, t('timeUnavailable'))}</p>
      <p>{t('dataRetrieved')}: {formatUtc(data.retrievedAt, locale, t('timeUnavailable'))}</p>
    </InfoHint></div>}
  </section>
}
