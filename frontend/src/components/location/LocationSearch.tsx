import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { searchLocations } from '../../api/locations'
import type { Location } from '../../types/location'
import { localizeError, useI18n } from '../../i18n'
import './LocationSearch.css'
import { useLocalizedPlace } from '../../hooks/useLocalizedPlace'
import { timezoneLabel } from './placeLabel'

type Props = {
  title?: string
  buttonLabel?: string
  busy: boolean
  /** The main search of the page: choosing a match opens it at once. Without this, a button confirms the choice. */
  selectOnChoose?: boolean
  onSelect: (location: Location) => void
}

type SearchState = 'idle' | 'loading' | 'results' | 'empty' | 'error'

export function LocationSearch({ busy, onSelect, title, buttonLabel, selectOnChoose = false }: Props) {
  const { language, t } = useI18n()
  const id = useId()
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<Location[]>([])
  const [error, setError] = useState<unknown>(null)
  const [state, setState] = useState<SearchState>('idle')
  const [activeIndex, setActiveIndex] = useState(-1)
  const [selectedLocation, setSelectedLocation] = useState<Location | null>(null)
  const searchRequest = useRef<AbortController | null>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const normalizedQuery = query.trim()
  const shownSelection = useLocalizedPlace(selectedLocation)

  useEffect(() => () => searchRequest.current?.abort(), [])

  useEffect(() => {
    if (normalizedQuery.length < 2 || selectedLocation?.name === normalizedQuery) return
    const controller = new AbortController()
    searchRequest.current?.abort()
    searchRequest.current = controller
    const timer = window.setTimeout(async () => {
      setState('loading')
      setResults([])
      setError(null)
      setActiveIndex(-1)
      try {
        const locations = await searchLocations(normalizedQuery, language, controller.signal)
        if (controller.signal.aborted || searchRequest.current !== controller) return
        setResults(locations)
        setState(locations.length === 0 ? 'empty' : 'results')
      } catch (cause) {
        if (controller.signal.aborted || searchRequest.current !== controller) return
        setError(cause)
        setState('error')
      } finally {
        if (searchRequest.current === controller) searchRequest.current = null
      }
    }, 300)
    return () => {
      window.clearTimeout(timer)
      controller.abort()
    }
  }, [language, normalizedQuery, selectedLocation])

  function submitSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !selectedLocation || state === 'loading') return
    onSelect(selectedLocation)
  }

  function updateQuery(value: string) {
    searchRequest.current?.abort()
    searchRequest.current = null
    setQuery(value)
    setSelectedLocation(null)
    setResults([])
    setError(null)
    setState('idle')
    setActiveIndex(-1)
  }

  function choose(location: Location) {
    searchRequest.current?.abort()
    searchRequest.current = null
    setActiveIndex(-1)
    setResults([])
    setState('idle')
    setSelectedLocation(location)
    setQuery(location.name)
    inputRef.current?.focus()
    if (selectOnChoose) onSelect(location)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing || event.keyCode === 229) return
    if (event.key === 'ArrowDown' && results.length > 0) {
      event.preventDefault()
      setActiveIndex(index => (index + 1) % results.length)
    } else if (event.key === 'ArrowUp' && results.length > 0) {
      event.preventDefault()
      setActiveIndex(index => index <= 0 ? results.length - 1 : index - 1)
    } else if (event.key === 'Enter' && activeIndex >= 0 && results[activeIndex]) {
      event.preventDefault()
      choose(results[activeIndex])
    }
  }

  const Heading = selectOnChoose ? 'h1' : 'h2'
  const describedBy = state === 'empty'
    ? `${id}-status`
    : state === 'error'
      ? `${id}-error`
      : undefined

  return (
    <section className="search-panel" aria-labelledby={`${id}-title`}>
      <Heading id={`${id}-title`}>{title ?? t('findPlace')}</Heading>
      <form className={selectOnChoose ? 'search-form search-form-direct' : 'search-form'} onSubmit={submitSearch}>
        <div className="search-field-wrap">
          <label htmlFor={`${id}-input`} className="sr-only">{t('placeNameLabel')}</label>
          <input
            id={`${id}-input`}
            ref={inputRef}
            role="combobox"
            aria-autocomplete="list"
            aria-expanded={state === 'results'}
            aria-controls={state === 'results' ? `${id}-results` : undefined}
            aria-activedescendant={activeIndex >= 0 ? `${id}-option-${results[activeIndex]?.id}` : undefined}
            aria-describedby={describedBy}
            autoComplete="off"
            value={query}
            onChange={event => updateQuery(event.target.value)}
            onKeyDown={handleKeyDown}
            placeholder={t('placePlaceholder')}
            maxLength={80}
            readOnly={busy} // unlike disabled, this keeps keyboard focus while the place loads
          />
        </div>
        {!selectOnChoose && <button className="location-search-button" type="submit" disabled={busy || state === 'loading' || !selectedLocation}>
          {state === 'loading' ? t('loading') : buttonLabel ?? t('search')}
        </button>}
      </form>
      {state === 'loading' && <p className="search-status" role="status">{t('loading')}</p>}
      {state === 'error' && error !== null && <p id={`${id}-error`} className="error search-status" role="alert">{localizeError(error, t)}</p>}
      {state === 'empty' && <p id={`${id}-status`} className="hint search-status" role="status">{t('emptySearch')}</p>}
      {!selectOnChoose && shownSelection && <p className="selected-place-confirmation" role="status">
        {t('selectedPlace')}: {[shownSelection.name, shownSelection.region, shownSelection.subregion, shownSelection.country].filter(Boolean).join(', ')}
      </p>}
      {state === 'results' && <ul id={`${id}-results`} className="results" role="listbox" aria-label={t('matchingLocations')}>
        {results.map((location, index) => {
          const administrativeArea = [location.region, location.subregion].filter(Boolean).join(', ')
          return <li key={location.id} role="presentation">
            <button
              id={`${id}-option-${location.id}`}
              type="button"
              role="option"
              aria-selected={activeIndex === index}
              className={activeIndex === index ? 'active' : ''}
              onClick={() => choose(location)}
              disabled={busy}
            >
              <span className="location-option-heading">
                <strong>{location.name}</strong>
                <span className="location-country">{location.country}</span>
              </span>
              <span className="location-option-detail">
                {[administrativeArea, `${location.latitude.toFixed(2)}, ${location.longitude.toFixed(2)}`, timezoneLabel(location.timezone, language)].filter(Boolean).join(' · ')}
              </span>
            </button>
          </li>
        })}
      </ul>}
    </section>
  )
}
