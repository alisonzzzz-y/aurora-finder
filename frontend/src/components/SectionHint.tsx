import type { ReactNode } from 'react'
import { useI18n } from '../i18n'
import { InfoHint } from './InfoHint'

/** The background notes of an opened section, kept out of the way behind one icon. */
export function SectionHint({ children }: { children: ReactNode }) {
  const { language } = useI18n()
  return <p className="section-hint">{language === 'zh' ? '关于这些数据' : 'About this data'}<InfoHint>{children}</InfoHint></p>
}
