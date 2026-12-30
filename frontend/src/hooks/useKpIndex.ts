import { useEffect, useState } from 'react'
import { getKpIndex } from '../api/kpIndex'
import { transientRetryDelay } from '../api/requestError'
import { freshStormData } from '../components/aurora/stormAlerts'
import type { KpIndexRecord } from '../types/kpIndex'

const REFRESH_MS = 120000

/** Current Kp readings and forecasts. Old data is left out rather than shown as current. */
export function useKpIndex() {
  const [state, setState] = useState<{ records: KpIndexRecord[]; loadedAt: number; status: 'loading' | 'ready' | 'unavailable' }>(
    () => ({ records: [], loadedAt: Date.now(), status: 'loading' }))
  useEffect(() => {
    const controller = new AbortController()
    let timer: number | undefined
    let attempt = 0
    async function load() {
      let nextMs = REFRESH_MS
      try {
        const data = await getKpIndex(controller.signal)
        const loadedAt = Date.now()
        const fresh = freshStormData(data, loadedAt)
        if (!controller.signal.aborted) setState({ records: fresh ? data.records : [], loadedAt, status: fresh ? 'ready' : 'unavailable' })
        attempt = 0
      } catch (cause) {
        const retryMs = transientRetryDelay(cause, attempt)
        // The backend may be waking, so the state stays as it is until the retries run out.
        if (retryMs !== null) { attempt += 1; nextMs = retryMs }
        else if (!controller.signal.aborted) setState({ records: [], loadedAt: Date.now(), status: 'unavailable' })
      }
      if (!controller.signal.aborted) timer = window.setTimeout(() => { void load() }, nextMs)
    }
    void load()
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [])
  return state
}
