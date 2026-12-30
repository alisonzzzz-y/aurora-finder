import { useEffect, useRef, type ReactNode } from 'react'
import { useI18n } from '../i18n'
import './DataPanel.css'

export type DataSection = { id: string; title: string; summary: ReactNode; content: ReactNode }
export type DataGroup = { title: string; sections: DataSection[] }

type Props = {
  groups: DataGroup[]
  /** null: closed. 'menu': the list of sections. Otherwise the id of the section that is open. */
  view: string | null
  onChange: (view: string | null) => void
}

const text = {
  zh: { title: '更多数据', back: '返回列表', close: '关闭' },
  en: { title: 'More data', back: 'Back to the list', close: 'Close' },
}

/** The phone menu: a side panel that lists the detailed sections and shows one at a time. */
export function DataPanel({ groups, view, onChange }: Props) {
  const { language } = useI18n()
  const c = text[language]
  const dialog = useRef<HTMLDialogElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const section = groups.flatMap(group => group.sections).find(item => item.id === view)

  useEffect(() => {
    const element = dialog.current
    if (!element) return
    if (view === null) { element.close(); return }
    if (!element.open) element.showModal()
    heading.current?.focus({ preventScroll: true })
  }, [view])

  return <dialog ref={dialog} className={`data-panel${section ? ' data-panel-wide' : ''}`} aria-labelledby="data-panel-title"
    onClose={() => onChange(null)} onClick={event => { if (event.target === event.currentTarget) onChange(null) }}>
    {view !== null && <div className="data-panel-content">
      <header>
        {section && <button type="button" className="data-panel-back" aria-label={c.back} onClick={() => onChange('menu')}>‹</button>}
        <h2 id="data-panel-title" ref={heading} tabIndex={-1}>{section?.title ?? c.title}</h2>
        <button type="button" className="data-panel-close" aria-label={c.close} onClick={() => onChange(null)}>×</button>
      </header>
      <div className="data-panel-body" key={view}>
        {section ? <>
          <p className="data-panel-summary">{section.summary}</p>
          {section.content}
        </> : groups.map(group => <nav key={group.title} aria-label={group.title}>
          <h3>{group.title}</h3>
          <ul>{group.sections.map(item => <li key={item.id}>
            <button type="button" onClick={() => onChange(item.id)}><strong>{item.title}</strong><span>{item.summary}</span></button>
          </li>)}</ul>
        </nav>)}
      </div>
    </div>}
  </dialog>
}
