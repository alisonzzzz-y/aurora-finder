import { useEffect, useRef, useState, type ReactNode } from 'react'
import { getKpIndex } from '../../api/kpIndex'
import { useI18n } from '../../i18n'
import { InfoHint } from '../InfoHint'
import { freshStormData, stormAlerts, type StormAlert } from './stormAlerts'
import { BackgroundAlerts } from './BackgroundAlerts'
import { kpStormLevel } from './kpChartData'
import { selectKpPeriods } from './kpPeriods'
import type { KpIndexRecord } from '../../types/kpIndex'
import './StormActivityAlert.css'

/** The global picture in one look: the latest reading, any strong activity, and more on request. */
export function StormActivityAlert({ children }: { children?: ReactNode }) {
  const { language, t } = useI18n()
  const zh = language === 'zh'
  const [alerts, setAlerts] = useState<StormAlert[]>([])
  const [reading, setReading] = useState<KpIndexRecord | null>(null)
  const [status, setStatus] = useState<'loading' | 'ready' | 'unavailable'>('loading')
  const [enabled, setEnabled] = useState(false)
  const [notice, setNotice] = useState('')
  const seen = useRef(new Set<string>())
  const text = (alert: StormAlert) => `${zh ? alert.kind === 'current' ? '当前时段地磁活动增强' : '未来强活动时段' : alert.kind === 'current' ? 'Elevated activity in the current period' : 'Upcoming strong activity'} · Kp ${alert.kp.toFixed(2)}`
  useEffect(() => {
    let active = true
    let controller: AbortController | undefined
    async function load() {
      controller?.abort()
      controller = new AbortController()
      const signal = controller.signal
      try {
        const data = await getKpIndex(signal)
        if (!active || signal.aborted) return
        const now = Date.now()
        const fresh = freshStormData(data, now)
        setStatus(fresh ? 'ready' : 'unavailable')
        setReading(fresh ? selectKpPeriods(data.records, now).reported ?? null : null)
        setAlerts(stormAlerts(data, now))
      } catch {
        if (!active || signal.aborted) return
        setStatus('unavailable')
        setReading(null)
        setAlerts([])
      }
    }
    void load()
    const timer = window.setInterval(() => { void load() }, 120000)
    return () => { active = false; controller?.abort(); window.clearInterval(timer) }
  }, [])

  useEffect(() => {
    if (!enabled || !('Notification' in window) || Notification.permission !== 'granted') return
    for (const alert of alerts) {
      if (seen.current.has(alert.key)) continue
      try {
        const notification = new Notification('Aurora Finder', {
          body: `${language === 'zh' ? alert.kind === 'current' ? '当前时段地磁活动增强' : '未来强活动时段' : alert.kind === 'current' ? 'Elevated activity in the current period' : 'Upcoming strong activity'} · Kp ${alert.kp.toFixed(2)}`,
          tag: alert.key,
        })
        notification.onclick = () => { window.focus(); notification.close() }
        seen.current.add(alert.key)
      } catch {
        // Synchronize UI with a failed external browser notification API.
        // oxlint-disable-next-line react/set-state-in-effect
        setEnabled(false)
        setNotice(language === 'zh' ? '浏览器通知不可用，页面提醒仍会更新。' : 'Browser notifications are unavailable. In-page alerts will still update.')
        break
      }
    }
  }, [alerts, enabled, language])

  async function toggle() {
    if (enabled) { setEnabled(false); return }
    if (!('Notification' in window)) {
      setNotice(zh ? '此浏览器不支持通知，页面提醒仍会更新。' : 'This browser does not support notifications. In-page alerts will still update.')
      return
    }
    try {
      const permission = await Notification.requestPermission()
      setEnabled(permission === 'granted')
      setNotice(permission === 'granted' ? '' : zh ? '未开启通知权限，页面提醒仍会更新。' : 'Notification permission is off. In-page alerts will still update.')
    } catch { setNotice(zh ? '无法开启浏览器通知。' : 'Could not enable browser notifications.') }
  }
  const time = (value: string) => new Intl.DateTimeFormat(zh ? 'zh-CN' : 'en-IE', { month:'short', day:'numeric', hour:'2-digit', minute:'2-digit', timeZoneName:'short' }).format(new Date(value))
  const level = reading && (reading.activityLevel === 'LOW' ? 'activityLow' : reading.activityLevel === 'MEDIUM' ? 'activityMedium' : 'activityHigh')
  return <section className="storm-activity-alert" data-severity={status === 'ready' && alerts.some(alert => kpStormLevel(alert.kp) >= 3) ? 'severe' : 'standard'} aria-labelledby="global-activity-title">
    <h2 id="global-activity-title">{zh ? '此刻的全球极光活动' : 'Global aurora activity now'}<InfoHint><p>{t('globalKpNote')}</p><p>{t('geomagneticScaleNote')}</p></InfoHint></h2>
    {reading && level && <p className="global-reading">
      <strong className={`activity-${reading.activityLevel.toLowerCase()}`}>{t(level)}</strong>
      <span>Kp {reading.kp.toFixed(2)} · {t(reading.type === 'OBSERVED' ? 'observedKp' : 'estimatedKp')} · {time(reading.periodStart)}</span>
    </p>}
    <div role="status" aria-live="polite">{alerts.length ? alerts.map(alert => <article className={`storm-alert-reading ${kpStormLevel(alert.kp) >= 3 ? 'storm-alert-severe' : ''}`} key={alert.key}>
      <strong>{text(alert)}</strong><time dateTime={alert.start}>{time(alert.start)} – {time(alert.end)}</time>
    </article>) : <p>{zh ? status === 'loading' ? '正在检查活动…' : status === 'unavailable' ? '全球活动数据暂不可用' : '未来 72 小时没有强活动预报' : status === 'loading' ? 'Checking activity…' : status === 'unavailable' ? 'Global activity data is unavailable' : 'No strong activity forecast in the next 72 hours'}</p>}</div>
    {children}
    <details className="panel-details">
      <summary>{zh ? '强活动提醒' : 'Strong activity alerts'}</summary>
      <div className="alert-actions">
        <button type="button" className="comparison-action" aria-pressed={enabled} onClick={() => { void toggle() }}>{zh ? enabled ? '关闭提醒' : '开启提醒' : enabled ? 'Turn off alerts' : 'Enable alerts'}</button>
        <BackgroundAlerts language={language} />
        <InfoHint>{zh ? '达到 NOAA 的 G1 时提醒，即 Kp 约为 5（4.67 也算）。当前时段使用观测或估算值，未来时段使用预报或估算值。全球活动不代表当地可见概率。数据来源：NOAA。网站打开期间每两分钟检查一次；开启“关闭网页后也提醒”后，服务器每五分钟检查并推送浏览器通知（iPhone 和 iPad 需先把网站添加到主屏幕）。每个时段及等级本次访问只通知一次。' : 'Alerts start at NOAA level G1, about Kp 5 (4.67 counts). Current periods use observed or estimated readings; future periods use forecasts or estimates. Global activity is not a local viewing probability. Source: NOAA. Checks run every two minutes while this page is open. With background alerts on, the server checks every five minutes and sends a browser notification after the page is closed (on iPhone and iPad, add the site to the Home Screen first). Each period and level is notified once per visit.'}</InfoHint>
      </div>
      {notice && <p role="status">{notice}</p>}
    </details>
  </section>
}
