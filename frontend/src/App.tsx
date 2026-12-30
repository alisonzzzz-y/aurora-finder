import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { getObservationFacts } from './api/observationFacts'
import type { Location } from './types/location'
import type { ObservationFacts } from './types/observationFacts'
import { LocationSearchPage } from './pages/LocationSearchPage'
import { I18nProvider, useI18n } from './i18n'
import { AssistantChatPanel } from './components/assistant/AssistantChatPanel'
import './App.css'
import { isProductionApiConfigured } from './api/apiUrl'
import { hasSlowRequest, subscribeSlowRequests } from './api/slowRequests'
import { usePhoneLayout } from './hooks/usePhoneLayout'

function AppContent() {
  const { language, setLanguage, t } = useI18n()
  const backendWaking = useSyncExternalStore(subscribeSlowRequests, hasSlowRequest)
  const [facts, setFacts] = useState<ObservationFacts | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const phone = usePhoneLayout()
  const [panel, setPanel] = useState<string | null>(null)
  const outlookRequest = useRef<AbortController | null>(null)

  useEffect(() => () => outlookRequest.current?.abort(), [])

  async function selectLocation(location: Location) {
    outlookRequest.current?.abort()
    const controller = new AbortController()
    outlookRequest.current = controller
    setBusy(true)
    setError('')
    setFacts(null)
    try {
      const result = await getObservationFacts(location.id, controller.signal)
      if (!controller.signal.aborted && outlookRequest.current === controller) setFacts(result)
    } catch (cause) {
      if (!controller.signal.aborted && outlookRequest.current === controller) {
        setError(cause instanceof Error ? cause.message : 'The selected location could not be loaded.')
      }
    } finally {
      if (outlookRequest.current === controller) {
        outlookRequest.current = null
        setBusy(false)
      }
    }
  }

  const selectedLocationId = facts?.outlook.location.id
  useEffect(() => {
    if (!selectedLocationId) return
    let request: AbortController | null = null
    const interval = window.setInterval(() => {
      request?.abort()
      request = new AbortController()
      const currentRequest = request
      getObservationFacts(selectedLocationId, currentRequest.signal)
        .then(result => {
          if (!currentRequest.signal.aborted) setFacts(current =>
            current?.outlook.location.id === selectedLocationId ? result : current)
        })
        .catch(() => {
          if (!currentRequest.signal.aborted) setFacts(current => {
            if (current?.outlook.location.id !== selectedLocationId) return current
            return {
              ...current,
              sourceStatus: 'UNAVAILABLE',
              auroraActivity: { ...current.auroraActivity, status: 'UNAVAILABLE', failureCode: 'NETWORK_ERROR', data: null },
              cloudForecast: { ...current.cloudForecast, status: 'UNAVAILABLE', failureCode: 'NETWORK_ERROR', data: null },
            }
          })
        })
    }, 5 * 60 * 1000)
    return () => {
      window.clearInterval(interval)
      request?.abort()
    }
  }, [selectedLocationId])

  return <div className="page-shell home-page-shell">
    <header className="site-header">
      <div className="brand"><span className="brand-mark">✦</span> {t('brand')}</div>
      <div className="header-tools">
        <div className="language-switch" role="group" aria-label={t('languageLabel')}>
          <button type="button" aria-label="English" aria-pressed={language === 'en'} className={language === 'en' ? 'active' : ''} onClick={() => setLanguage('en')}>EN</button>
          <button type="button" aria-label="简体中文" aria-pressed={language === 'zh'} className={language === 'zh' ? 'active' : ''} onClick={() => setLanguage('zh')}>中文</button>
        </div>
        {phone && <button type="button" className="menu-button" aria-haspopup="dialog" aria-expanded={panel !== null} aria-label={language === 'zh' ? '更多数据' : 'More data'} onClick={() => setPanel('menu')}><span aria-hidden="true" /></button>}
      </div>
    </header>
    {!isProductionApiConfigured && <p className="deployment-config-alert" role="alert">{t('apiOriginMissing')}</p>}
    {backendWaking && <p className="backend-waking-notice" role="status">{t('backendWaking')}</p>}
    <main>
      <LocationSearchPage busy={busy} facts={facts} error={error} onSelect={selectLocation} phone={phone} panel={panel} onPanel={setPanel} />
    </main>
    <AssistantChatPanel locationId={selectedLocationId} />
    <footer>{t('footer')}</footer>
  </div>
}

export default function App() {
  return <I18nProvider><AppContent /></I18nProvider>
}
