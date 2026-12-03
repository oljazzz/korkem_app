import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../api'
import type { ClientSummary, InvoiceListItem } from '../api/types'
import { useIsAdmin } from '../auth/AuthContext'
import { Alert } from '../components/Alert'
import { MoreActions } from '../components/MoreActions'
import { Icon } from '../components/Icon'
import { MergeClientsModal } from '../components/MergeClientsModal'
import { WhatsAppButton } from '../components/WhatsAppButton'
import { useSettings } from '../lib/settings'
import { debtText, phonesOf } from '../lib/whatsapp'
import { PaymentBadge } from '../components/PaymentBadge'
import { rowProps } from '../components/RowActions'
import { SkeletonList } from '../components/Skeleton'
import { useToast } from '../components/Toast'
import { fmt, fmtDate, fmtMoney } from '../lib/format'
import { ClientForm } from './ClientsPage'
import { useTranslation } from 'react-i18next'

/** Client card: contacts, debt, purchase history and favourite products, with "repeat last order". */
export function ClientPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const toast = useToast()
  const { t } = useTranslation()
  const [data, setData] = useState<ClientSummary | null>(null)
  const [error, setError] = useState<string | null>(null)
  const isAdmin = useIsAdmin()
  const [editing, setEditing] = useState(false)
  const [merging, setMerging] = useState(false)
  const [version, setVersion] = useState(0)
  const { company } = useSettings()
  // Unpaid invoices, listed in the debt reminder
  const [unpaid, setUnpaid] = useState<InvoiceListItem[]>([])

  useEffect(() => {
    let alive = true
    api.clients.summary(Number(id)).then((d) => alive && setData(d)).catch((e: Error) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [id, version])

  const hasDebt = (data?.client.debt ?? 0) > 0
  useEffect(() => {
    if (!hasDebt) return
    let alive = true
    api.invoices.list({ clientId: Number(id), dueOnly: 'true', size: 30 })
      .then((p) => alive && setUnpaid(p.items))
      .catch(() => alive && setUnpaid([]))
    return () => {
      alive = false
    }
  }, [id, version, hasDebt])

  if (error) return <section className="page"><Alert>{error}</Alert></section>
  const c = data?.client
  const phones = c?.phone?.split(',').map((p) => p.trim()).filter(Boolean) ?? []

  return (
    <section className="page client">
      <div className="breadcrumbs">
        <Link to="/clients">{t('client.breadcrumb')}</Link> › {c?.name ?? '…'}
      </div>
      <header className="client__head">
        <div className="client__who">
          <h1 className="page-title">{c?.name ?? t('common.loading')}</h1>
          {c && (
            <ul className="client__meta">
              {phones.map((p) => (
                <li key={p}>
                  <a className="text-link" href={`tel:${p.replace(/[^\d+]/g, '')}`}>{p}</a>
                </li>
              ))}
              {c.city && <li>{c.city}</li>}
              {c.address && <li className="muted">{c.address}</li>}
            </ul>
          )}
          {c?.note && <p className="client__note">{c.note}</p>}
        </div>
        <div className="client__actions">
          <MoreActions>
            <button className="btn btn--ghost" onClick={() => setEditing(true)} disabled={!c}>
              <Icon name="edit" />{t('client.edit')}
            </button>
            {isAdmin && (
              <button className="btn btn--ghost" onClick={() => setMerging(true)} disabled={!c}
                title={t('client.mergeTitle')}>
                <Icon name="merge" />{t('client.merge')}
              </button>
            )}
            {c && hasDebt && (
              <WhatsAppButton phones={phonesOf(c.phone)} label={t('whatsapp.remind')} className="btn btn--ghost"
                text={() => debtText(c, unpaid, company.name, company.phone, t)} />
            )}
            <Link className="btn btn--ghost" to={`/clients/${id}/act`} title={t('client.actTitle')}>
              <Icon name="report" />{t('client.act')}
            </Link>
          </MoreActions>
          <button
            className="btn btn--outline"
            disabled={!data || data.invoiceCount === 0}
            title={t('client.repeatTitle')}
            onClick={() => navigate(`/invoices/new?client=${id}&repeat=1`)}
          >
            <Icon name="repeat" />{t('client.repeat')}
          </button>
          <button className="btn btn--primary" disabled={!c} onClick={() => navigate(`/invoices/new?client=${id}`)}>
            <Icon name="plus" />{t('client.newInvoice')}
          </button>
        </div>
      </header>

      <div className={`kpis ${data ? '' : 'is-loading'}`}>
        <div className={`stat ${c && c.debt > 0 ? 'stat--debt' : ''}`}>
          <div className="stat__label">{t('client.debt')}</div>
          <div className="stat__value">{c ? fmtMoney(c.debt) : '—'}<span className="stat__unit">₸</span></div>
          {c && c.openingDebt > 0 && <div className="stat__exact">{t('client.openingDebt', { amount: fmtMoney(c.openingDebt) })}</div>}
        </div>
        <div className="stat stat--plain">
          <div className="stat__label">{t('client.invoices')}</div>
          <div className="stat__value">{data ? fmt(data.invoiceCount) : '—'}</div>
        </div>
        <div className="stat stat--plain">
          <div className="stat__label">{t('client.total')}</div>
          <div className="stat__value">{data ? fmtMoney(data.total) : '—'}<span className="stat__unit">₸</span></div>
        </div>
        <div className="stat stat--plain">
          <div className="stat__label">{t('client.last')}</div>
          <div className="stat__value stat__value--date">{data?.lastInvoiceAt ? fmtDate(data.lastInvoiceAt) : '—'}</div>
        </div>
      </div>

      <div className="grid-2 client__grid">
        <div className="card">
          <div className="card__head">
            <h2 className="card__title">{t('client.recentInvoices')}</h2>
            {data && data.invoiceCount > data.recentInvoices.length && (
              <Link className="text-link" to={`/invoices?client=${id}`}>{t('client.all', { count: fmt(data.invoiceCount) })}</Link>
            )}
          </div>
          {!data ? <SkeletonList rows={5} /> : data.recentInvoices.length === 0 ? (
            <p className="muted">{t('client.noInvoices')}</p>
          ) : (
            <table className="table table--compact">
              <tbody>
                {data.recentInvoices.map((i) => (
                  <tr key={i.id} {...rowProps(() => navigate(`/invoices/${i.id}`))}>
                    <td>
                      <span className="strong nowrap">№ {i.number}</span>
                      <span className="cell-sub">{fmtDate(i.createdAt)}</span>
                    </td>
                    <td><PaymentBadge status={i.status} /></td>
                    <td className="num strong">{fmtMoney(i.total)} ₸</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
        <div className="card">
          <div className="card__head">
            <h2 className="card__title">{t('client.topProducts')}</h2>
            <span className="card__sub">{t('client.topProductsSub')}</span>
          </div>
          {!data ? <SkeletonList rows={5} /> : data.topProducts.length === 0 ? (
            <p className="muted">{t('common.noData')}</p>
          ) : (
            <ol className="top-products">
              {data.topProducts.map((p) => (
                <li key={p.name}>
                  <span className="top-products__name">{p.name}</span>
                  <span className="top-products__meta">{t('client.topProductMeta', { quantity: fmt(p.quantity), times: p.invoices })}</span>
                  <span className="top-products__sum">{fmtMoney(p.total)} ₸</span>
                </li>
              ))}
            </ol>
          )}
        </div>
      </div>

      {merging && c && (
        <MergeClientsModal
          clientId={c.id}
          onClose={() => setMerging(false)}
          onMerged={(r) => {
            setMerging(false)
            toast.show(t('client.merged', { name: r.removedName, count: r.movedInvoices }))
            if (r.primary.id === c.id) setVersion((v) => v + 1)
            else navigate(`/clients/${r.primary.id}`, { replace: true })
          }}
        />
      )}
      {editing && c && (
        <ClientForm
          client={c}
          onClose={() => setEditing(false)}
          onSaved={() => {
            setEditing(false)
            setVersion((v) => v + 1)
            toast.show(t('client.saved'))
          }}
        />
      )}
    </section>
  )
}
