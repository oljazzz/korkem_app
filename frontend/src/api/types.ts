export interface Page<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface Client {
  id: number
  name: string
  address: string | null
  phone: string | null
  city: string | null
  note: string | null
  openingDebt: number
  /** Full "name - address", as printed on documents. */
  displayName: string
  /** Name without phone numbers, for lists. */
  label: string
  /** Town/market, or the address without phone numbers. */
  place: string | null
  /** Opening debt plus what is still owed on invoices. */
  debt: number
}

export interface TopProduct {
  name: string
  quantity: number
  total: number
  invoices: number
}

export interface ClientSummary {
  client: Client
  invoiceCount: number
  total: number
  lastInvoiceAt: string | null
  recentInvoices: InvoiceListItem[]
  topProducts: TopProduct[]
}

/** A client in a merge: the figures that decide which record stays. */
export interface MergeSide {
  client: Client
  invoiceCount: number
  lastInvoiceAt: string | null
}

export interface MergePlan {
  primary: MergeSide
  secondary: MergeSide
}

export interface MergeResult {
  primary: Client
  movedInvoices: number
  removedName: string
}

export interface Debts {
  total: number
  debtors: { client: Client; debt: number }[]
}

export interface InvoiceSummary {
  count: number
  total: number
  due: number
}

export interface CityCount {
  city: string
  clients: number
}

export type PaymentStatus = 'PAID' | 'PARTIAL' | 'UNPAID'
export type PaymentMethod = 'CASH' | 'CARD' | 'TRANSFER'

export interface Payment {
  id: number
  invoiceId: number
  amount: number
  paidOn: string
  method: PaymentMethod
  methodLabel: string
  note: string | null
  createdBy: string | null
  createdAt: string
}

export interface Category {
  id: number
  name: string
  sortOrder: number | null
}

export interface Product {
  id: number
  categoryId: number | null
  categoryName: string | null
  name: string
  price: number
  sortOrder: number | null
  /** How much one unit holds, in packUnit (kg or l). */
  packAmount: number | null
  packUnit: 'KG' | 'L' | null
  /** Colours; empty when the product is sold without them. */
  variants: ProductVariant[]
}

export interface ProductVariant {
  id: number
  name: string
  /** Own price; null = the product price. */
  price: number | null
  active: boolean
  sortOrder: number | null
}

/** One thing that can go on an invoice line: a product, or one colour of it. */
export interface ProductOption {
  productId: number
  variantId: number | null
  label: string
  productName: string
  variantName: string | null
  price: number
  packAmount: number | null
  packUnit: 'KG' | 'L' | null
  categoryId: number | null
  categoryName: string | null
  /** On how many of the chosen client's invoices it appears (0 without a client). */
  timesBought?: number
}

export interface GroupMember {
  productId: number
  name: string
  variantName: string
  price: number
  invoiceLines: number
}

export interface GroupSuggestion {
  name: string
  categoryId: number | null
  categoryName: string | null
  price: number
  packAmount: number | null
  packUnit: 'KG' | 'L' | null
  /** Same product spelled differently: merge without colours. */
  duplicates: boolean
  members: GroupMember[]
}

export type UnitCode = 'SHT' | 'KG' | 'M' | 'L' | 'PACK'

export interface Unit {
  value: UnitCode
  label: string
}

export interface InvoiceListItem {
  id: number
  number: number
  clientId: number | null
  /** Short client name (no phone numbers). */
  clientName: string | null
  clientPlace: string | null
  createdAt: string
  total: number
  paid: number
  due: number
  status: PaymentStatus
}

export interface InvoiceLine {
  id?: number | null
  categoryId: number | null
  categoryName: string | null
  productId: number | null
  variantId?: number | null
  productName: string
  unit: UnitCode
  unitLabel?: string
  price: number
  quantity: number
  discount: number | null
  total: number
  /** Sent by the server; not shown in the UI. */
  vat?: number
  sortOrder: number | null
  /** Pack size of the product, for the weight on the printed invoice (sent by the server). */
  packAmount?: number | null
  packUnit?: 'KG' | 'L' | null
}

export interface Invoice {
  id: number
  number: number
  clientId: number | null
  /** Full "name - address" of the client. */
  clientName: string | null
  clientLabel: string | null
  createdAt: string
  createdBy: string | null
  lines: InvoiceLine[]
  total: number
  vat: number
  paid: number
  due: number
  status: PaymentStatus
  /** Created before payments were tracked; counts as paid. */
  legacyPaid: boolean
}

export type Role = 'ADMIN' | 'MANAGER'

export interface User {
  id: number
  username: string
  firstName: string | null
  lastName: string | null
  email: string | null
  timeZone: string | null
  role: Role
  active: boolean
  /** The password was set by an admin; nothing else works until the user replaces it. */
  mustChangePassword: boolean
  /** Logins need a code from an authenticator app after the password. */
  twoFactor: boolean
}

/** A line of the reconciliation statement: an invoice (debit) or a payment on it (credit). */
export interface ReconciliationEntry {
  date: string
  kind: 'INVOICE' | 'PAYMENT'
  invoiceId: number
  invoiceNumber: number
  method: PaymentMethod | null
  /** From before payments were tracked: settled as issued (debit and credit are both its total). */
  legacyPaid: boolean
  debit: number
  credit: number
}

/** Opening and closing balances: positive when the client owes us. */
export interface Reconciliation {
  client: Client
  from: string
  to: string
  opening: number
  entries: ReconciliationEntry[]
  debit: number
  credit: number
  closing: number
}

export interface Company {
  name: string
  bin: string | null
  address: string | null
  phone: string | null
  chiefAccountant: string | null
  releaseAllowedBy: string | null
}

export interface Settings {
  company: Company
}

export interface SalesRow {
  productName: string
  /** Product a colour belongs to; equals productName for products without colours. */
  groupName: string
  categoryName: string | null
  quantity: number
  avgPrice: number
  total: number
  vat: number
  invoices: number
  /** Invoices of the whole product, its colours together. */
  groupInvoices: number
  /** Label of the unit the quantity is in ("дана"); null when lines used several units. */
  unit: string | null
}

export interface SalesReport {
  from: string | null
  to: string | null
  invoiceCount: number
  rows: SalesRow[]
  totalQuantity: number
  total: number
  vat: number
  /** As in {@link SalesRow}, for the total quantity. */
  unit: string | null
}

export interface Kpi {
  revenue: number
  invoices: number
  avgCheck: number
  vat: number
  clients: number
}

export interface Ranked {
  /** Client id in the top-clients list. */
  id: number | null
  name: string
  revenue: number
  quantity: number
  invoices: number
}

export interface Dashboard {
  from: string
  to: string
  /** The period the KPIs are compared with: the same dates a year or a month earlier, or the one just before. */
  previousFrom: string
  previousTo: string
  granularity: 'day' | 'month'
  current: Kpi
  previous: Kpi
  series: { label: string; start: string; revenue: number; invoices: number }[]
  topProducts: Ranked[]
  topClients: Ranked[]
  categories: Ranked[]
  lastInvoiceAt: string | null
}

export type AuditAction = 'CREATE' | 'UPDATE' | 'DELETE' | 'MERGE' | 'LOGIN' | 'LOGIN_FAILED' | 'LOGOUT_ALL' | 'EXPORT'
export type AuditEntityType = 'INVOICE' | 'PAYMENT' | 'CLIENT' | 'PRODUCT' | 'CATEGORY' | 'USER' | 'SETTINGS'

/** One field's change: `old` is missing on creation, `new` on deletion. */
export interface AuditChange {
  old?: unknown
  new?: unknown
}

export interface AuditEntry {
  id: number
  at: string
  username: string | null
  action: AuditAction
  entityType: AuditEntityType
  entityId: number | null
  entityLabel: string | null
  changes: Record<string, AuditChange>
  traceId: string | null
  ip: string | null
}
