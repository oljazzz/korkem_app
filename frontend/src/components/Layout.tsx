import { useEffect, useRef, useState, type ReactNode } from 'react'
import { NavLink, Outlet, useLocation, useNavigate, useNavigationType } from 'react-router-dom'
import { useAuth } from '../auth/AuthContext'
import { AccountModal } from './AccountModal'
import { Icon, type IconName } from './Icon'
import { Logo } from './Ornament'
import { useTranslation } from 'react-i18next'
import { usePageTitle } from '../lib/useDocumentTitle'
import { applyTheme, currentTheme, onSystemThemeChange, saveTheme, type Theme } from '../lib/theme'


type NavItem = { to: string; label: NavKey; short?: NavKey; icon: IconName; end?: boolean; adminOnly?: boolean; tab?: boolean }

type NavKey = 'nav.home' | 'nav.homeShort' | 'nav.invoices' | 'nav.invoicesShort' | 'nav.reports' | 'nav.products' | 'nav.productsShort' | 'nav.clients' | 'nav.users' | 'nav.settings' | 'nav.audit'

// `tab` items sit in the phone tab bar; the rest go under «Тағы». Labels are kk.json keys.
const NAV: NavItem[] = [
  { to: '/', label: 'nav.home', short: 'nav.homeShort', icon: 'home', end: true, tab: true },
  { to: '/invoices', label: 'nav.invoices', short: 'nav.invoicesShort', icon: 'invoice', tab: true },
  // A shop looks prices up more often than it reads reports: the price list gets the phone tab
  { to: '/reports', label: 'nav.reports', icon: 'report' },
  { to: '/products', label: 'nav.products', short: 'nav.productsShort', icon: 'tag', tab: true },
  { to: '/clients', label: 'nav.clients', icon: 'client', tab: true },
  { to: '/users', label: 'nav.users', icon: 'users', adminOnly: true },
  { to: '/settings', label: 'nav.settings', icon: 'settings', adminOnly: true },
  { to: '/audit', label: 'nav.audit', icon: 'history', adminOnly: true },
]


/**
 * Keyboard shortcuts, as in Gmail: «/» jumps to the page's search, «N» opens a new invoice.
 * Matched by key position, so they work with the Kazakh and Russian layouts too, and never
 * while typing in a field or with a dialog open.
 */
function useShortcuts() {
  const navigate = useNavigate()
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey || e.defaultPrevented) return
      const el = e.target as HTMLElement | null
      if (el && (el.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(el.tagName))) return
      if (document.querySelector('[role="dialog"], [aria-modal="true"]')) return
      if (e.code === 'Slash') {
        const search = document.querySelector<HTMLInputElement>('main input[type="search"]')
        if (!search) return
        e.preventDefault()
        search.focus()
        search.select()
      } else if (e.code === 'KeyN' && !e.shiftKey) {
        e.preventDefault()
        navigate('/invoices/new')
      }
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [navigate])
}

/** The section a path belongs to, for the tab title; a new invoice has a name of its own. */
function pageName(pathname: string): NavKey | 'invoiceEdit.newTitle' | null {
  if (pathname === '/invoices/new') return 'invoiceEdit.newTitle'
  const item = NAV.filter((n) => (n.end ? pathname === n.to : pathname === n.to || pathname.startsWith(`${n.to}/`)))
    .sort((a, b) => b.to.length - a.to.length)[0]
  return item ? item.label : null
}

export function Layout() {
  const { user, logout } = useAuth()
  const { t } = useTranslation()
  const [theme, setTheme] = useState<Theme>(currentTheme)
  const [account, setAccount] = useState(false)
  const nav = NAV.filter((n) => !n.adminOnly || user?.role === 'ADMIN')
  useShortcuts()
  const { pathname } = useLocation()
  const navType = useNavigationType()
  // A new section opens at its top, as a new page would; Back keeps where you were
  useEffect(() => {
    if (navType !== 'POP') window.scrollTo(0, 0)
  }, [pathname, navType])
  const page = pageName(pathname)
  usePageTitle(page && t(page))
  // Picking a theme here overrides the system setting from then on
  const toggleTheme = () => {
    const next = theme === 'light' ? 'dark' : 'light'
    saveTheme(next)
    setTheme(next)
  }

  useEffect(() => applyTheme(theme), [theme])
  useEffect(() => onSystemThemeChange(setTheme), [])

  return (
    <div className="shell">
      <aside className="rail">
        <NavLink to="/" className="rail__brand" aria-label={t('app.homeLink')}>
          <Logo size={38} />
          <span className="rail__name">
            {t('app.name')}
            <small>{t('app.tagline')}</small>
          </span>
        </NavLink>

        <nav className="rail__nav" aria-label={t('nav.sections')}>
          {nav.map((n) => (
            <NavLink
              key={n.to}
              to={n.to}
              end={n.end}
              className={({ isActive }) => `rail__link ${isActive ? 'is-active' : ''}`}
            >
              <Icon name={n.icon} />
              <span>{t(n.label)}</span>
            </NavLink>
          ))}
        </nav>

        <div className="rail__foot">
          <div className="rail__user">
            <span className="avatar">{user?.username.slice(0, 1).toUpperCase()}</span>
            <span className="rail__who">
              {user?.firstName || user?.username}
              <small>{user ? t(`role.${user.role}`) : ''} · {t('app.city')}</small>
            </span>
          </div>
          <div className="rail__actions">
            <button
              className="icon-btn"
              title={theme === 'light' ? t('theme.dark') : t('theme.light')}
              aria-label={t('theme.toggle')}
              onClick={toggleTheme}
            >
              <Icon name={theme === 'light' ? 'moon' : 'sun'} />
            </button>
            <button className="icon-btn" title={t('account.open')} aria-label={t('account.open')} onClick={() => setAccount(true)}>
              <Icon name="lock" />
            </button>
            <button className="icon-btn" title={t('auth.logout')} aria-label={t('auth.logout')} onClick={logout}>
              <Icon name="logout" />
            </button>
          </div>
        </div>
      </aside>

      <main className="main">
        {user?.role === 'ADMIN' && !user.twoFactor && (
          <div className="tfa-banner" role="status">
            <p>{t('tfa.banner')}</p>
            <button type="button" className="btn btn--primary btn--s" onClick={() => setAccount(true)}>{t('tfa.bannerAction')}</button>
          </div>
        )}
        <Outlet />
      </main>

      <TabBar items={nav} theme={theme} onToggleTheme={toggleTheme} onAccount={() => setAccount(true)} onLogout={logout} />
      {account && <AccountModal onClose={() => setAccount(false)} />}
    </div>
  )
}

/** Phone navigation: four main sections at the bottom, the rest (and account actions) under «Тағы». */
function TabBar({ items, theme, onToggleTheme, onAccount, onLogout }: {
  items: NavItem[]
  theme: Theme
  onToggleTheme: () => void
  onAccount: () => void
  onLogout: () => void
}) {
  const [open, setOpen] = useState(false)
  const { t } = useTranslation()
  const { pathname } = useLocation()
  const sheetRef = useRef<HTMLDivElement>(null)
  const more = items.filter((n) => !n.tab)
  const moreActive = more.some((n) => pathname.startsWith(n.to))

  // Close the sheet on Escape or a tap outside it (links close it themselves)
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false)
    const onDown = (e: PointerEvent) => {
      if (!sheetRef.current?.contains(e.target as Node) && !(e.target as Element).closest('.tabbar__more')) setOpen(false)
    }
    window.addEventListener('keydown', onKey)
    window.addEventListener('pointerdown', onDown)
    return () => {
      window.removeEventListener('keydown', onKey)
      window.removeEventListener('pointerdown', onDown)
    }
  }, [open])

  return (
    <>
      {open && (
        <div ref={sheetRef} className="tabbar__sheet" id="tabbar-more" role="menu" aria-label={t('nav.moreSections')}>
          {more.map((n) => (
            <NavLink key={n.to} to={n.to} role="menuitem" onClick={() => setOpen(false)} className={({ isActive }) => `tabbar__sheet-link ${isActive ? 'is-active' : ''}`}>
              <Icon name={n.icon} />
              {t(n.label)}
            </NavLink>
          ))}
          <button type="button" role="menuitem" className="tabbar__sheet-link" onClick={onToggleTheme}>
            <Icon name={theme === 'light' ? 'moon' : 'sun'} />
            {theme === 'light' ? t('theme.dark') : t('theme.light')}
          </button>
          <button type="button" role="menuitem" className="tabbar__sheet-link" onClick={() => { setOpen(false); onAccount() }}>
            <Icon name="lock" />
            {t('account.open')}
          </button>
          <button type="button" role="menuitem" className="tabbar__sheet-link" onClick={() => { setOpen(false); onLogout() }}>
            <Icon name="logout" />
            {t('auth.logout')}
          </button>
        </div>
      )}
      <nav className="tabbar" aria-label={t('nav.sections')}>
        {items.filter((n) => n.tab).map((n) => (
          <NavLink key={n.to} to={n.to} end={n.end} onClick={() => setOpen(false)} className={({ isActive }) => `tabbar__link ${isActive ? 'is-active' : ''}`}>
            <Icon name={n.icon} size={22} />
            <span>{t(n.short ?? n.label)}</span>
          </NavLink>
        ))}
        <button
          type="button"
          className={`tabbar__link tabbar__more ${moreActive || open ? 'is-active' : ''}`}
          aria-expanded={open}
          aria-controls="tabbar-more"
          onClick={() => setOpen((v) => !v)}
        >
          <Icon name="more" size={22} />
          <span>{t('nav.more')}</span>
        </button>
      </nav>
    </>
  )
}

/** The page one level up: /clients/98 → /clients, /products/grouping → /products, /reports → / */
function parentPath(path: string) {
  const parts = path.split('/').filter(Boolean)
  return parts.length > 1 ? `/${parts.slice(0, -1).join('/')}` : '/'
}

/**
 * Back arrow before a page title. Goes back in the app's own history when there is one
 * (so filters and scroll of the previous page are kept), otherwise to the page one level up.
 * Hidden on the home page, which has nowhere to go back to, and on desktop for a section's own page.
 */
export function BackButton({ to }: { to?: string }) {
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const { t } = useTranslation()
  if (pathname === '/') return null
  // A section's own page (Invoices, Clients…) is one click away in the side menu on desktop
  const section = !to && pathname.split('/').filter(Boolean).length <= 1
  const back = () => {
    const idx = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (!to && idx > 0) navigate(-1)
    else navigate(to ?? parentPath(pathname))
  }
  return (
    <button type="button" className={`icon-btn back-btn ${section ? 'back-btn--section' : ''}`} onClick={back} aria-label={t('common.back')} title={t('common.back')}>
      <Icon name="back" size={22} />
    </button>
  )
}

export function PageHeader({ eyebrow, title, children }: { eyebrow?: string; title: string; children?: ReactNode }) {
  return (
    <header className="page-head">
      <div>
        {eyebrow && <div className="eyebrow">{eyebrow}</div>}
        <div className="page-title-row">
          <BackButton />
          <h1 className="page-title">{title}</h1>
        </div>
      </div>
      {children && <div className="page-head__actions">{children}</div>}
    </header>
  )
}
