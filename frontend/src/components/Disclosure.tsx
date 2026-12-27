import { useState, type ReactNode } from 'react'
import './Disclosure.css'

type Props = {
  id?: string
  title: string
  /** One short line that tells what is inside, or its key result. */
  summary?: ReactNode
  /** Removes the content again on closing, for example to stop a playing video. */
  unmountOnClose?: boolean
  children: ReactNode
}

/** A section that shows only its title until it is opened. Its content loads on first opening. */
export function Disclosure({ id, title, summary, unmountOnClose = false, children }: Props) {
  const [mounted, setMounted] = useState(false)
  return <details id={id} className="disclosure" onToggle={event => {
    if (event.target !== event.currentTarget) return
    if (event.currentTarget.open) setMounted(true)
    else if (unmountOnClose) setMounted(false)
  }}>
    <summary>
      <span className="disclosure-text"><h3>{title}</h3>{summary && <span className="disclosure-summary">{summary}</span>}</span>
      <span className="disclosure-chevron" aria-hidden="true" />
    </summary>
    {mounted && <div className="disclosure-body">{children}</div>}
  </details>
}
