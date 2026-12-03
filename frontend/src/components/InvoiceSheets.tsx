import { useEffect, useRef, useState, type ReactNode } from 'react'
import { api } from '../api'
import type { Client, Unit, UnitCode } from '../api/types'
import { calcLine, fmt, fmt2, fmtMoney, fmtPack, parseNum } from '../lib/format'
import { Icon } from './Icon'
import { ColourChips } from './ColourChips'
import { boughtHint, loadProducts, type PickOption } from '../lib/productPick'
import { Sheet, SheetSearch, Stepper } from './Sheet'
import { useTranslation } from 'react-i18next'

/** Results of a search typed into a sheet; waits a moment after typing before asking the server. */
function useSearch<T>(query: string, load: (q: string) => Promise<T[]>) {
  const [result, setResult] = useState<{ query: string; items: T[] } | null>(null)
  const loadRef = useRef(load)
  useEffect(() => {
    loadRef.current = load
  })
  useEffect(() => {
    let alive = true
    const timer = setTimeout(() => {
      loadRef.current(query)
        .then((items) => alive && setResult({ query, items }))
        .catch(() => alive && setResult({ query, items: [] }))
    }, query ? 200 : 0)
    return () => {
      alive = false
      clearTimeout(timer)
    }
  }, [query])
  return { items: result?.items ?? null, stale: result !== null && result.query !== query }
}

/** Phone: pick the invoice's client from a full-screen searchable list. */
export function ClientSheet({ onPick, onNew, onClose }: {
  onPick: (c: Client) => void
  onNew: () => void
  onClose: () => void
}) {
  const [query, setQuery] = useState('')
  const [recent, setRecent] = useState<Client[]>([])
  const { t } = useTranslation()
  const { items, stale } = useSearch(query, (q) => api.clients.list({ q, size: 40 }).then((p) => p.items))
  useEffect(() => {
    let alive = true
    api.clients.recent().then((r) => alive && setRecent(r)).catch(() => undefined)
    return () => {
      alive = false
    }
  }, [])
  // Before typing: the clients invoiced last on top, then everyone else
  const showRecent = !query && recent.length > 0
  const recentIds = new Set(recent.map((c) => c.id))
  const rest = showRecent ? items?.filter((c) => !recentIds.has(c.id)) : items
  const row = (c: Client) => (
    <li key={c.id}>
      <button type="button" className="pick-row" onClick={() => onPick(c)}>
        <span className="pick-row__main">{c.label}</span>
        {(c.place || c.phone) && <span className="pick-row__sub">{[c.place, c.phone].filter(Boolean).join(' · ')}</span>}
      </button>
    </li>
  )
  return (
    <Sheet title={t('sheet.pickClient')} onClose={onClose}>
      <SheetSearch value={query} onChange={setQuery} placeholder={t('sheet.clientSearch')} autoFocus />
      <button type="button" className="sheet-new" onClick={onNew}>
        <Icon name="plus" />{t('sheet.newClient')}
      </button>
      {showRecent && (
        <>
          <h3 className="pick-heading">{t('sheet.recentClients')}</h3>
          <ul className="pick-list">{recent.map(row)}</ul>
          <h3 className="pick-heading">{t('sheet.allClients')}</h3>
        </>
      )}
      <PickList loading={!items} stale={stale} empty={rest?.length === 0 && !showRecent ? t('sheet.clientNotFound') : null}>
        {rest?.map(row)}
      </PickList>
    </Sheet>
  )
}

function PickList({ loading, stale, empty, children }: {
  loading: boolean
  stale: boolean
  empty: string | null
  children: ReactNode
}) {
  const { t } = useTranslation()
  if (loading) return <p className="muted sheet-msg">{t('common.loading')}</p>
  if (empty) return <p className="muted sheet-msg">{empty}</p>
  return <ul className={`pick-list ${stale ? 'is-stale' : ''}`}>{children}</ul>
}

export interface LineDraft {
  pick: PickOption
  price: number
  quantity: number
  discount: number | null
  unit: UnitCode
}

/**
 * Phone: add a product (search, then quantity) or change an existing line.
 * Price, unit and discount are tucked under «Қосымша»: they rarely change from the price list.
 */
export function ProductSheet({ units, clientId, initial, startPick, onSubmit, onDelete, onClose }: {
  units: Unit[]
  /** A product already chosen (in the cart): opens on its details, and back closes the sheet. */
  startPick?: PickOption
  /** The invoice's client: their usual products are listed first. */
  clientId: number | null
  /** The line being changed; without it the sheet adds a new one. */
  initial?: LineDraft
  /** {@code again}: keep the sheet open for the next product. */
  onSubmit: (line: LineDraft, again: boolean) => void
  onDelete?: () => void
  onClose: () => void
}) {
  const [pick, setPick] = useState<PickOption | null>(initial?.pick ?? startPick ?? null)
  const [quantity, setQuantity] = useState(initial ? String(initial.quantity) : '1')
  const [price, setPrice] = useState(initial ? String(initial.price) : startPick ? String(startPick.opt.price) : '')
  const [discount, setDiscount] = useState(initial?.discount ? String(initial.discount) : '')
  const [unit, setUnit] = useState<UnitCode>(initial?.unit ?? 'SHT')
  const [error, setError] = useState<string | null>(null)
  const { t } = useTranslation()
  const extrasChanged = !!initial && (!!initial.discount || initial.unit !== 'SHT' || initial.price !== initial.pick.opt.price)

  const choose = (o: PickOption) => {
    setPick(o)
    setPrice(String(o.opt.price))
    setError(null)
  }

  const p = parseNum(price)
  const q = parseNum(quantity)
  const d = parseNum(discount)
  const calc = p !== null && q !== null && q > 0 ? calcLine(p, q, d) : null

  const submit = (again: boolean) => {
    if (!pick) return
    if (q === null || q <= 0) return setError(t('sheet.quantityRequired'))
    if (p === null || p < 0) return setError(t('sheet.priceRequired'))
    if (d !== null && (d < 0 || d > 100)) return setError(t('sheet.discountRange'))
    onSubmit({ pick, price: p, quantity: q, discount: d, unit }, again)
    if (again) {
      setPick(null)
      setQuantity('1')
      setDiscount('')
      setUnit('SHT')
    }
  }

  if (!pick) {
    return <ProductSearch clientId={clientId} onChoose={choose} onClose={onClose} onBack={initial ? () => setPick(initial.pick) : undefined} />
  }

  return (
    <Sheet
      title={initial ? t('sheet.lineTitle') : t('sheet.addProduct')}
      onClose={onClose}
      onBack={initial ? undefined : startPick ? onClose : () => setPick(null)}
      footer={
        <>
          <button type="button" className="btn btn--primary btn--lg" onClick={() => submit(false)}>
            {initial ? t('common.save') : <><Icon name="plus" />{t('sheet.add')}{calc ? ` · ${fmt2(calc.total)} ₸` : ''}</>}
          </button>
          {!initial && !startPick && (
            <button type="button" className="btn btn--outline btn--lg" onClick={() => submit(true)} aria-label={t('sheet.addAgainLabel')}>
              {t('sheet.again')}
            </button>
          )}
        </>
      }
    >
      <div className="pick-detail">
        <div className="pick-detail__head">
          <div>
            <div className="pick-detail__name">{pick.label}</div>
            <div className="pick-detail__meta">
              {[`${fmtMoney(pick.opt.price)} ₸`, fmtPack(pick.opt.packAmount, pick.opt.packUnit), pick.opt.categoryName].filter(Boolean).join(' · ')}
            </div>
          </div>
          {!startPick && <button type="button" className="btn btn--ghost btn--s" onClick={() => setPick(null)}>{t('sheet.change')}</button>}
        </div>
        <div className="pick-detail__qty">
          <span className="stack__label">{t('sheet.quantityIn', { unit: units.find((u) => u.value === unit)?.label ?? unit })}</span>
          <Stepper value={quantity} onChange={(v) => { setQuantity(v); setError(null) }} />
        </div>
        {error && <p className="field__error" role="alert">{error}</p>}
        {/* Below the quantity: a long colour list loads late and must not push the stepper away */}
        {pick.opt.variantId && (
          <ColourChips productId={pick.opt.productId} selectedVariantId={pick.opt.variantId} onPick={choose} />
        )}

        <details className="pick-more" open={extrasChanged}>
          <summary>{t('sheet.extras')}</summary>
          <div className="pick-more__grid">
            <label className="stack">
              <span className="stack__label">{t('sheet.price')}</span>
              <input className="input num-input" inputMode="decimal" value={price} onChange={(e) => setPrice(e.target.value)} />
            </label>
            <label className="stack">
              <span className="stack__label">{t('sheet.unit')}</span>
              <select className="input" value={unit} onChange={(e) => setUnit(e.target.value as UnitCode)}>
                {units.map((u) => <option key={u.value} value={u.value}>{u.label}</option>)}
              </select>
            </label>
            <label className="stack">
              <span className="stack__label">{t('sheet.discount')}</span>
              <input className="input num-input" inputMode="decimal" placeholder="0" value={discount} onChange={(e) => setDiscount(e.target.value)} />
            </label>
          </div>
        </details>

        {onDelete && (
          <button type="button" className="btn btn--ghost pick-detail__delete" onClick={onDelete}>
            <Icon name="trash" />{t('sheet.deleteLine')}
          </button>
        )}
      </div>
    </Sheet>
  )
}

function ProductSearch({ clientId, onChoose, onClose, onBack }: {
  clientId: number | null
  onChoose: (o: PickOption) => void
  onClose: () => void
  onBack?: () => void
}) {
  const [query, setQuery] = useState('')
  const { t } = useTranslation()
  const { items, stale } = useSearch(query, (q) => loadProducts(q, null, clientId))
  return (
    <Sheet title={t('sheet.pickProduct')} onClose={onClose} onBack={onBack}>
      <SheetSearch value={query} onChange={setQuery} placeholder={t('sheet.productSearch')} autoFocus />
      <PickList loading={!items} stale={stale} empty={items?.length === 0 ? t('sheet.productNotFound') : null}>
        {items?.map((o) => (
          <li key={o.id}>
            <button type="button" className="pick-row" onClick={() => onChoose(o)}>
              <span className="pick-row__main">{o.label}</span>
              <span className="pick-row__sub">
                {boughtHint(o.opt) && <span className="pick-row__bought">{boughtHint(o.opt)} · </span>}
                <b>{fmtMoney(o.opt.price)} ₸</b>
                {[fmtPack(o.opt.packAmount, o.opt.packUnit), o.opt.categoryName].filter(Boolean).map((x) => ` · ${x}`)}
              </span>
            </button>
          </li>
        ))}
      </PickList>
    </Sheet>
  )
}

/** What the cart needs to know about a line already on the invoice. */
export interface CartLine {
  key: number
  productId: number | null
  variantId?: number | null
  quantity: number
}

const pickKey = (productId: number | null, variantId?: number | null) => `${productId ?? 0}:${variantId ?? ''}`

/**
 * Phone: the main way to fill an invoice. The client's usual products are listed first; «+» puts one on the
 * invoice and turns into a quantity stepper, tapping the name opens price, unit and discount.
 * The bar at the bottom keeps the running total in sight.
 */
export function CartSheet({ clientId, clientLabel, dateLabel, lines, total, onRepeat, onChangeClient, onAdd, onQuantity, onRemove, onOpenLine, onOpenPick, onDone }: {
  clientId: number | null
  clientLabel: string
  /** «Бүгін, 03.12» or the invoice's date. */
  dateLabel: string
  lines: CartLine[]
  total: number
  /** Copies the client's last invoice; absent when they have none. */
  onRepeat?: () => void
  onChangeClient: () => void
  onAdd: (pick: PickOption) => void
  onQuantity: (key: number, quantity: number) => void
  onRemove: (key: number) => void
  onOpenLine: (key: number) => void
  onOpenPick: (pick: PickOption) => void
  onDone: () => void
}) {
  const [query, setQuery] = useState('')
  const { t } = useTranslation()
  const { items, stale } = useSearch(query, (q) => loadProducts(q, null, clientId))
  const byPick = new Map(lines.map((l) => [pickKey(l.productId, l.variantId), l]))
  const usual = !query && items?.some((o) => o.opt.timesBought)

  return (
    <Sheet
      title={clientLabel}
      subtitle={<>{dateLabel} · <button type="button" className="link-btn" onClick={onChangeClient}>{t('sheet.change').toLowerCase()}</button></>}
      action={onRepeat && (
        <button type="button" className="btn btn--outline btn--s sheet__action" onClick={onRepeat} title={t('invoiceEdit.repeatTitle')}>
          <Icon name="repeat" size={16} />{t('invoiceEdit.repeat')}
        </button>
      )}
      onClose={onDone}
      onBack={onDone}
      footer={
        <>
          <div className="cart-sum" aria-live="polite">
            <span className="cart-sum__count">{t('cart.count', { count: lines.length })}</span>
            <span className="cart-sum__total">{fmtMoney(total)} ₸</span>
          </div>
          <button type="button" className="btn btn--primary btn--lg cart-done" onClick={onDone}>
            {t('cart.review')}<Icon name="arrowRight" />
          </button>
        </>
      }
    >
      <SheetSearch value={query} onChange={setQuery} placeholder={t('cart.search')} />
      {usual && <h3 className="cart-heading">{t('cart.usual')}</h3>}
      <PickList loading={!items} stale={stale} empty={items?.length === 0 ? t('sheet.productNotFound') : null}>
        {items?.map((o) => {
          const line = byPick.get(pickKey(o.opt.productId, o.opt.variantId))
          return (
            <li key={o.id} className={`cart-row ${line ? 'is-in' : ''}`}>
              <button type="button" className="cart-row__main" onClick={() => (line ? onOpenLine(line.key) : onOpenPick(o))}>
                <span className="cart-row__name">{o.label}</span>
                {/* One short line: price and how often they buy it (or the pack size) */}
                <span className="cart-row__sub">
                  {fmtMoney(o.opt.price)} ₸
                  {boughtHint(o.opt)
                    ? <span className="pick-row__bought"> · {boughtHint(o.opt)}</span>
                    : fmtPack(o.opt.packAmount, o.opt.packUnit) && ` · ${fmtPack(o.opt.packAmount, o.opt.packUnit)}`}
                </span>
              </button>
              {line ? (
                <div className="cart-row__qty">
                  <button type="button" className="cart-row__btn" aria-label={line.quantity <= 1 ? t('cart.remove', { name: o.label }) : t('stepper.decrease', { label: o.label })}
                    onClick={() => (line.quantity <= 1 ? onRemove(line.key) : onQuantity(line.key, Math.ceil(line.quantity) - 1))}>
                    {line.quantity <= 1 ? <Icon name="trash" size={18} /> : '−'}
                  </button>
                  <button type="button" className="cart-row__n" onClick={() => onOpenLine(line.key)} aria-label={t('cart.quantityOf', { name: o.label })}>
                    {fmt(line.quantity)}
                  </button>
                  <button type="button" className="cart-row__btn" aria-label={t('stepper.increase', { label: o.label })}
                    onClick={() => onQuantity(line.key, Math.floor(line.quantity) + 1)}>+</button>
                </div>
              ) : (
                <button type="button" className="cart-row__add" aria-label={t('cart.add', { name: o.label })} onClick={() => onAdd(o)}>
                  <Icon name="plus" />
                </button>
              )}
            </li>
          )
        })}
      </PickList>
    </Sheet>
  )
}
