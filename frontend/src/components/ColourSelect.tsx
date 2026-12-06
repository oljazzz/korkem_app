import { useEffect, useId, useState } from 'react'
import { api } from '../api'
import type { Product } from '../api/types'
import { pickFor, type PickOption } from '../lib/productPick'
import { useTranslation } from 'react-i18next'
import { Field } from './Field'
import { Select } from './Select'

/**
 * Colour of the selected product as one dropdown: switch colour without searching again.
 * A paste has 40 colours; as chips they took half the form.
 */
export function ColourSelect({ productId, selectedVariantId, onPick, asField }: {
  productId: number
  selectedVariantId: number | null
  onPick: (o: PickOption) => void
  /** In a labelled form: its own «Түсі» row, like the fields around it. */
  asField?: boolean
}) {
  const [product, setProduct] = useState<Product | null>(null)
  const { t } = useTranslation()
  const id = useId()
  useEffect(() => {
    let alive = true
    api.products.get(productId).then((p) => alive && setProduct(p)).catch(() => undefined)
    return () => {
      alive = false
    }
  }, [productId])
  const colours = product?.variants.filter((v) => v.active) ?? []
  if (!product || colours.length < 2) return null
  const select = (
    <Select id={id} value={String(selectedVariantId ?? '')} ariaLabel={t('colour.label')}
      options={colours.map((v) => ({ value: String(v.id), label: v.name }))}
      onChange={(value) => {
        const v = colours.find((c) => c.id === Number(value))
        if (v) onPick(pickFor(product, v))
      }} />
  )
  if (asField) return <Field label={t('colour.label')}>{select}</Field>
  return (
    <div className="colour-select">
      <label className="colour-select__label" htmlFor={id}>{t('colour.labelColon')}</label>
      {select}
    </div>
  )
}
