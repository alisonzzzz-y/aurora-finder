import type { ReactNode } from 'react'
import './PageSection.css'

type Props = {
  id?: string
  title: string
  /** One short line that tells what is inside, or its key result. */
  summary?: ReactNode
  children: ReactNode
}

/** A titled part of the page. The title stands beside its content, or above it on narrow screens. */
export function PageSection({ id, title, summary, children }: Props) {
  return <div id={id} className="page-section">
    <div className="page-section-heading">
      <h3 className="page-section-title" tabIndex={-1}>{title}</h3>
      {summary && <p className="page-section-summary">{summary}</p>}
    </div>
    <div className="page-section-body">{children}</div>
  </div>
}
