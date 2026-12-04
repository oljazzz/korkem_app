import { useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { Navigate } from 'react-router-dom'
import { ApiError } from '../api/http'
import { Alert } from '../components/Alert'
import { useAuth } from '../auth/AuthContext'
import { Icon } from '../components/Icon'
import { Horns, Logo } from '../components/Ornament'
import { useTranslation } from 'react-i18next'
import { usePageTitle } from '../lib/useDocumentTitle'

export function LoginPage() {
  const { user, login } = useAuth()
  const { t } = useTranslation()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [remember, setRemember] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [showPassword, setShowPassword] = useState(false)
  const [capsLock, setCapsLock] = useState(false)
  // Two-step login: the server asked for a code from the authenticator app
  const [needCode, setNeedCode] = useState(false)
  const [code, setCode] = useState('')
  const codeRef = useRef<HTMLInputElement>(null)
  usePageTitle(t('login.submit'))
  const detectCaps = (e: KeyboardEvent<HTMLInputElement>) => setCapsLock(e.getModifierState('CapsLock'))

  if (user) return <Navigate to="/" replace />

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await login(username, password, remember, needCode ? code : undefined)
    } catch (err) {
      if (err instanceof ApiError && err.fields.totp) {
        // The first time it only asks (the field appears focused); after a code was typed, the code was wrong
        if (needCode) {
          setError(err.message)
          codeRef.current?.focus()
        }
        setNeedCode(true)
        setCode('')
      } else {
        setError((err as Error).message)
      }
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="login">
      <section className="login__art" aria-hidden="true">
        <div className="login__pattern" />
        <div className="login__brand">
          <Logo size={48} />
          <span>{t('app.name')}</span>
        </div>
        <div className="login__quote">
          <Horns width={88} strokeWidth={2.4} />
          <p>{t('login.quote')}</p>
        </div>
      </section>
      <form className="login__card" onSubmit={submit}>
        <div className="eyebrow">{t('login.eyebrow')}</div>
        <h1 className="login__title">{t('login.title')}</h1>
        <p className="muted">{t('login.intro')}</p>
        <label className="stack">
          <span className="stack__label">{t('login.username')}</span>
          <input className="input" autoComplete="username" autoCapitalize="none" autoCorrect="off" spellCheck={false}
            autoFocus value={username} onChange={(e) => { setUsername(e.target.value); setNeedCode(false) }} />
        </label>
        <label className="stack">
          <span className="stack__label">{t('login.password')}</span>
          <span className="password">
            <input
              className="input"
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              aria-describedby={capsLock ? 'caps-warning' : undefined}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              onKeyDown={detectCaps}
              onKeyUp={detectCaps}
              onBlur={() => setCapsLock(false)}
            />
            <button
              type="button"
              className="password__toggle"
              aria-label={showPassword ? t('login.hidePassword') : t('login.showPassword')}
              aria-pressed={showPassword}
              onClick={() => setShowPassword((v) => !v)}
            >
              <Icon name={showPassword ? 'eyeOff' : 'eye'} />
            </button>
          </span>
          {capsLock && (
            <span className="caps-warning" id="caps-warning" role="status">
              <Icon name="warning" size={16} />
              {t('login.capsLock')}
            </span>
          )}
        </label>
        {needCode && (
          <label className="stack">
            <span className="stack__label">{t('login.code')}</span>
            <input ref={codeRef} autoFocus className="input login__code" inputMode="text" autoComplete="one-time-code"
              autoCapitalize="none" autoCorrect="off" spellCheck={false} maxLength={20} aria-describedby="code-hint"
              value={code} onChange={(e) => setCode(e.target.value)} />
            <span className="field__hint" id="code-hint">{t('login.codeHint')}</span>
          </label>
        )}
        <label className="checkbox">
          <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} />
          {t('login.remember')}
        </label>
        {error && <Alert onClose={() => setError(null)}>{error}</Alert>}
        <button className="btn btn--primary btn--lg btn--block" disabled={busy || !username || !password || (needCode && !code.trim())}>
          {busy ? t('login.submitting') : t('login.submit')}
        </button>
        <p className="login__help muted">{t('login.help')}</p>
        <p className="app-version">{t('login.version', { version: __APP_VERSION__ })}</p>
      </form>
    </div>
  )
}
