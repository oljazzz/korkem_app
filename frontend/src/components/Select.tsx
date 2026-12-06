import { useEffect, useId, useRef, useState } from 'react'
import { useNarrow } from '../lib/useNarrow'

export interface SelectOption {
  value: string
  label: string
}

/**
 * A select that opens the same list as the product search (AsyncSelect): same box, ▾,
 * rows and highlight, instead of the browser's own menu. Phones keep the native picker.
 */
export function Select({ value, options, onChange, id, ariaLabel }: {
  value: string
  options: SelectOption[]
  onChange: (value: string) => void
  id?: string
  ariaLabel?: string
}) {
  const narrow = useNarrow()
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  // Near the bottom of a dialog the list opens upwards, where there is room for it
  const [up, setUp] = useState(false)
  const boxRef = useRef<HTMLDivElement>(null)
  const listRef = useRef<HTMLUListElement>(null)
  const listId = useId()
  const selected = options.findIndex((o) => o.value === value)

  useEffect(() => {
    if (!open) return
    const onDoc = (e: MouseEvent) => {
      if (boxRef.current && !boxRef.current.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', onDoc)
    return () => document.removeEventListener('mousedown', onDoc)
  }, [open])

  // Keep the highlighted row in view while moving with the arrow keys
  useEffect(() => {
    if (open) listRef.current?.children[active]?.scrollIntoView({ block: 'nearest' })
  }, [open, active])

  if (narrow) {
    return (
      <select id={id} className="input" aria-label={ariaLabel} value={value} onChange={(e) => onChange(e.target.value)}>
        {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
      </select>
    )
  }

  const show = () => {
    const box = boxRef.current?.getBoundingClientRect()
    const scroller = boxRef.current?.closest('.modal')?.getBoundingClientRect()
    const bottom = Math.min(window.innerHeight, scroller?.bottom ?? Infinity)
    const top = Math.max(0, scroller?.top ?? 0)
    const need = Math.min(300, options.length * 46 + 12)
    setUp(!!box && bottom - box.bottom < need && box.top - top > bottom - box.bottom)
    setActive(Math.max(selected, 0))
    setOpen(true)
  }
  const pick = (o: SelectOption) => {
    setOpen(false)
    if (o.value !== value) onChange(o.value)
  }

  return (
    <div className="combo" ref={boxRef}>
      <div className="combo__control">
        <button
          type="button"
          id={id}
          className="combo__input combo__button"
          role="combobox"
          aria-label={ariaLabel}
          aria-haspopup="listbox"
          aria-expanded={open}
          aria-controls={listId}
          aria-activedescendant={open ? `${listId}-${active}` : undefined}
          onClick={(e) => {
            // Inside a <label>, a click on its text arrives here too: let it only focus
            if (e.detail === 0 && !open) return
            if (open) setOpen(false)
            else show()
          }}
          onKeyDown={(e) => {
            if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
              e.preventDefault()
              if (!open) return show()
              setActive((a) => (e.key === 'ArrowDown' ? Math.min(a + 1, options.length - 1) : Math.max(a - 1, 0)))
            } else if (e.key === 'Home' && open) {
              e.preventDefault()
              setActive(0)
            } else if (e.key === 'End' && open) {
              e.preventDefault()
              setActive(options.length - 1)
            } else if ((e.key === 'Enter' || e.key === ' ') && open) {
              e.preventDefault()
              if (options[active]) pick(options[active])
            } else if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault()
              show()
            } else if (e.key === 'Escape' && open) {
              e.stopPropagation()
              setOpen(false)
            } else if (e.key === 'Tab') {
              setOpen(false)
            }
          }}
        >
          {options[selected]?.label ?? ''}
        </button>
        <span className="combo__arrow" aria-hidden="true" onMouseDown={(e) => {
          e.preventDefault()
          if (open) setOpen(false)
          else show()
        }}>▾</span>
      </div>
      {open && (
        <ul className={`combo__list ${up ? 'combo__list--up' : ''}`} role="listbox" id={listId} ref={listRef}>
          {options.map((o, i) => (
            <li
              key={o.value}
              id={`${listId}-${i}`}
              role="option"
              aria-selected={i === selected}
              className={`combo__option ${i === active ? 'is-active' : ''} ${i === selected ? 'is-selected' : ''}`}
              onMouseEnter={() => setActive(i)}
              onMouseDown={(e) => {
                e.preventDefault()
                pick(o)
              }}
            >
              <span className="combo__label">{o.label}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
