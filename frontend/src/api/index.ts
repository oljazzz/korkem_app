import { http } from './http'
import type { AuditEntry, Category, CityCount, Client, ClientSummary, GroupSuggestion, InvoiceSummary, ProductOption, Company, Dashboard, Debts, MergePlan, MergeResult, MergeSide, Invoice, InvoiceListItem, Page, Payment, PaymentMethod, Product, Reconciliation, SalesReport, Settings, Unit, User } from './types'

export interface ListParams {
  q?: string
  page?: number
  size?: number
  [key: string]: string | number | null | undefined
}

function crud<T, R>(base: string) {
  return {
    list: (p: ListParams = {}) => http.get<Page<T>>(base, p),
    get: (id: number) => http.get<T>(`${base}/${id}`),
    create: (body: R) => http.post<T>(base, body),
    update: (id: number, body: R) => http.put<T>(`${base}/${id}`, body),
    remove: (id: number) => http.delete(`${base}/${id}`),
  }
}

export type ClientRequest = {
  name: string
  address: string | null
  phone: string | null
  city: string | null
  note: string | null
  openingDebt: number | null
}
export type PaymentRequest = { amount: number; paidOn: string; method: PaymentMethod; note: string | null }
export type CompanyRequest = Omit<Company, never>
export type CategoryRequest = { name: string; sortOrder: number | null }
export type ProductRequest = {
  categoryId: number | null
  name: string
  price: number
  sortOrder: number | null
  packAmount: number | null
  packUnit: 'KG' | 'L' | null
  variants: { id: number | null; name: string; price: number | null; active: boolean }[]
}
export type InvoiceRequest = {
  clientId: number | null
  /** Document date, YYYY-MM-DD (Almaty); omitted keeps the current date. */
  date?: string | null
  lines: {
    categoryId: number | null
    productId: number | null
    variantId: number | null
    productName: string
    unit: string
    price: number
    quantity: number
    discount: number | null
    sortOrder: number | null
  }[]
}
export type UserRequest = Omit<User, 'id' | 'mustChangePassword' | 'twoFactor'> & { password: string | null }

export const api = {
  settings: () => http.get<Settings>('/api/settings'),
  updateCompany: (body: CompanyRequest) => http.put<Company>('/api/settings/company', body),
  clients: {
    ...crud<Client, ClientRequest>('/api/clients'),
    summary: (id: number) => http.get<ClientSummary>(`/api/clients/${id}/summary`),
    /** Clients invoiced most recently, newest first. */
    recent: (limit = 8) => http.get<Client[]>('/api/clients/recent', { limit }),
    lastInvoice: (id: number) => http.get<Invoice>(`/api/clients/${id}/last-invoice`),
    reconciliation: (id: number, from: string | null, to: string | null) =>
      http.get<Reconciliation>(`/api/clients/${id}/reconciliation`, { from, to }),
    debtors: (limit = 50) => http.get<Debts>('/api/clients/debtors', { limit }),
    cities: () => http.get<CityCount[]>('/api/clients/cities'),
    duplicates: () => http.get<MergeSide[][]>('/api/clients/duplicates'),
    mergePlan: (clientId: number, otherId: number) => http.get<MergePlan>('/api/clients/merge-plan', { clientId, otherId }),
    merge: (clientId: number, otherId: number) => http.post<MergeResult>('/api/clients/merge', { clientId, otherId }),
  },
  payments: {
    list: (invoiceId: number) => http.get<Payment[]>(`/api/invoices/${invoiceId}/payments`),
    add: (invoiceId: number, body: PaymentRequest) => http.post<Payment>(`/api/invoices/${invoiceId}/payments`, body),
    remove: (id: number) => http.delete(`/api/payments/${id}`),
    methods: () => http.get<{ value: PaymentMethod; label: string }[]>('/api/payments/methods'),
  },
  categories: {
    ...crud<Category, CategoryRequest>('/api/categories'),
    all: () => http.get<Category[]>('/api/categories/all'),
  },
  products: {
    ...crud<Product, ProductRequest>('/api/products'),
    /** With a client, the products they buy most come first. */
    options: (q: string, categoryId: number | null = null, clientId: number | null = null, limit = 30) =>
      http.get<ProductOption[]>('/api/products/options', { q, categoryId, clientId, limit }),
    grouping: () => http.get<GroupSuggestion[]>('/api/products/grouping'),
    group: (name: string, members: { productId: number; variantName: string }[]) =>
      http.post<{ product: Product; variants: number; removedProducts: number; movedLines: number }>('/api/products/group', { name, members }),
  },
  invoices: {
    list: (p: ListParams = {}) => http.get<Page<InvoiceListItem>>('/api/invoices', p),
    summary: (p: ListParams = {}) => http.get<InvoiceSummary>('/api/invoices/summary', p),
    get: (id: number) => http.get<Invoice>(`/api/invoices/${id}`),
    create: (body: InvoiceRequest) => http.post<Invoice>('/api/invoices', body),
    update: (id: number, body: InvoiceRequest) => http.put<Invoice>(`/api/invoices/${id}`, body),
    remove: (id: number) => http.delete(`/api/invoices/${id}`),
    units: () => http.get<Unit[]>('/api/invoices/units'),
  },
  reports: {
    dashboard: (from: string, to: string) => http.get<Dashboard>('/api/reports/dashboard', { from, to }),
    sales: (p: { from?: string; to?: string; clientId?: number | null; city?: string | null; invoiceIds?: string }) =>
      http.get<SalesReport>('/api/reports/sales', p),
  },
  /** Excel files; each takes the same filters as the screen it exports. */
  exports: {
    invoices: (p: ListParams) => http.download('/api/export/invoices', p),
    debtors: () => http.download('/api/export/debtors'),
    prices: (p: ListParams) => http.download('/api/export/prices', p),
    sales: (p: ListParams) => http.download('/api/export/sales', p),
    reconciliation: (id: number, from: string | null, to: string | null) =>
      http.download(`/api/export/clients/${id}/reconciliation`, { from, to }),
  },
  audit: {
    list: (p: ListParams = {}) => http.get<Page<AuditEntry>>('/api/audit', p),
  },
  users: {
    list: () => http.get<User[]>('/api/users'),
    create: (body: UserRequest) => http.post<User>('/api/users', body),
    update: (id: number, body: UserRequest) => http.put<User>(`/api/users/${id}`, body),
    remove: (id: number) => http.delete(`/api/users/${id}`),
    /** Ends every session of the user, on all devices. */
    signOut: (id: number) => http.post<void>(`/api/users/${id}/sign-out`, {}),
    /** Turns two-step login off for a user who lost their phone; their sessions end. */
    resetTwoFactor: (id: number) => http.post<void>(`/api/users/${id}/reset-2fa`, {}),
  },
  twoFactor: {
    /** A new key for the authenticator app (as a QR code and as text). */
    setup: () => http.post<{ secret: string; uri: string }>('/api/auth/2fa/setup', {}),
    /** Turns it on with a first code from the app; returns the one-time recovery codes. */
    enable: (code: string) => http.post<{ codes: string[] }>('/api/auth/2fa/enable', { code }),
    disable: (password: string, code: string) => http.post<void>('/api/auth/2fa/disable', { password, code }),
  },
}
