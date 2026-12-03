import { api } from '../api'
import type { Product, ProductOption as ProductPick, ProductVariant } from '../api/types'
import type { Option } from '../components/AsyncSelect'
import { t } from '../i18n'
import { fmtMoney, fmtPack } from './format'

export type PickOption = Option & { opt: ProductPick }

/** "Bought 3 times" for a client's usual products, otherwise nothing. */
export const boughtHint = (o: ProductPick) => (o.timesBought ? t('sheet.timesBought', { count: o.timesBought }) : null)

/**
 * Products without colours and each colour of the rest; colours get negative ids so they never clash.
 * With a client, what they usually buy comes first.
 */
export const loadProducts = (text: string, categoryId: number | null = null, clientId: number | null = null): Promise<PickOption[]> =>
  api.products.options(text, categoryId, clientId).then((items) =>
    items.map((o) => ({
      id: o.variantId ? -o.variantId : o.productId,
      label: o.label,
      hint: [boughtHint(o), `${fmtMoney(o.price)} ₸`, fmtPack(o.packAmount, o.packUnit) || null, o.categoryName].filter(Boolean).join(' · '),
      opt: o,
    })),
  )

/** Option built from a product and one of its colours (used when switching colour with the chips). */
export function pickFor(product: Product, variant: ProductVariant | null): PickOption {
  const label = variant ? `${product.name} — ${variant.name}` : product.name
  const price = variant?.price ?? product.price
  return {
    id: variant ? -variant.id : product.id,
    label,
    opt: {
      productId: product.id, variantId: variant?.id ?? null, label, productName: product.name,
      variantName: variant?.name ?? null, price, packAmount: product.packAmount, packUnit: product.packUnit,
      categoryId: product.categoryId, categoryName: product.categoryName,
    },
  }
}
