import { useEffect, useId, useRef, useState, type MouseEvent, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from './Icon'

/**
 * Secondary page actions: shown in the row on wider screens, folded behind a «⋯» button on phones,
 * so the main action keeps the space. The buttons themselves are passed as children.
 */
export function MoreActions({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  const id = useId()
  const { t } = useTranslation()

  useEffect(() => {
    if (!open) return
    const outside = (e: PointerEvent) => {
      if (!ref.current?.contains(e.target as Node)) setOpen(false)
    }
    const escape = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false)
    document.addEventListener('pointerdown', outside)
    document.addEventListener('keydown', escape)
    return () => {
      document.removeEventListener('pointerdown', outside)
      document.removeEventListener('keydown', escape)
    }
  }, [open])

  // A chosen action closes the menu; one that opens its own list (WhatsApp with several phones) keeps it
  const picked = (e: MouseEvent) => {
    const target = e.target as Element
    if (target.closest('[aria-haspopup]') || !target.closest('a, button')) return
    setOpen(false)
  }

  return (
    <div className="more-actions" ref={ref}>
      <button type="button" className="btn btn--outline btn--icon more-actions__toggle" aria-label={t('common.more')}
        aria-expanded={open} aria-controls={id} onClick={() => setOpen((o) => !o)}>
        <Icon name="more" />
      </button>
      <div id={id} className={`more-actions__items ${open ? 'is-open' : ''}`} onClick={picked}>
        {children}
      </div>
    </div>
  )
}
