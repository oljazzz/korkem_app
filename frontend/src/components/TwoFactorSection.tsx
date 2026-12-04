import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api'
import { useAuth } from '../auth/AuthContext'
import { Alert } from './Alert'
import { QrCode } from './QrCode'

type Step = { kind: 'idle' } | { kind: 'scan'; secret: string; uri: string } | { kind: 'codes'; codes: string[] } | { kind: 'off' }

/** The user's own two-step login: turn it on with an authenticator app, or off with password and code. */
export function TwoFactorSection() {
  const { t } = useTranslation()
  const { user, refresh } = useAuth()
  const [step, setStep] = useState<Step>({ kind: 'idle' })
  const [code, setCode] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [copied, setCopied] = useState(false)

  const run = async (task: () => Promise<void>) => {
    setBusy(true)
    setError(null)
    try {
      await task()
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  const start = () => run(async () => {
    const s = await api.twoFactor.setup()
    setCode('')
    setStep({ kind: 'scan', ...s })
  })
  const confirm = (e: FormEvent) => {
    e.preventDefault()
    run(async () => {
      const { codes } = await api.twoFactor.enable(code.trim())
      setStep({ kind: 'codes', codes })
    })
  }
  const turnOff = (e: FormEvent) => {
    e.preventDefault()
    run(async () => {
      await api.twoFactor.disable(password, code.trim())
      setPassword('')
      setCode('')
      setStep({ kind: 'idle' })
      await refresh()
    })
  }
  const done = () => run(async () => {
    setStep({ kind: 'idle' })
    await refresh()
  })
  const copy = (codes: string[]) => {
    navigator.clipboard?.writeText(codes.join('\n')).then(() => setCopied(true), () => undefined)
  }

  const on = user?.twoFactor
  return (
    <section className="tfa">
      <h3 className="account__heading">{t('tfa.title')}</h3>
      {step.kind === 'codes' ? (
        <>
          <p>{t('tfa.codesText')}</p>
          <ol className="tfa__codes">{step.codes.map((c) => <li key={c} className="mono">{c}</li>)}</ol>
          <div className="account__confirm">
            <button type="button" className="btn btn--outline" onClick={() => copy(step.codes)}>
              {copied ? t('tfa.copied') : t('tfa.copy')}
            </button>
            <button type="button" className="btn btn--primary" disabled={busy} onClick={done}>{t('tfa.saved')}</button>
          </div>
        </>
      ) : step.kind === 'scan' ? (
        <form onSubmit={confirm}>
          <ol className="tfa__steps">
            <li>{t('tfa.step1')}</li>
            <li>{t('tfa.step2')}</li>
          </ol>
          <div className="tfa__scan">
            <QrCode value={step.uri} label={t('tfa.qrLabel')} />
            <div>
              <p className="muted">{t('tfa.manual')}</p>
              <code className="tfa__secret">{step.secret.match(/.{1,4}/g)?.join(' ')}</code>
            </div>
          </div>
          <label className="stack">
            <span className="stack__label">{t('tfa.step3')}</span>
            <input className="input tfa__input" inputMode="numeric" autoComplete="one-time-code" maxLength={7} autoFocus
              value={code} onChange={(e) => setCode(e.target.value)} />
          </label>
          {error && <Alert onClose={() => setError(null)}>{error}</Alert>}
          <div className="account__confirm">
            <button className="btn btn--primary" disabled={busy || code.trim().length < 6}>{t('tfa.confirm')}</button>
            <button type="button" className="btn btn--ghost" onClick={() => setStep({ kind: 'idle' })}>{t('common.cancel')}</button>
          </div>
        </form>
      ) : step.kind === 'off' ? (
        <form onSubmit={turnOff}>
          <label className="stack">
            <span className="stack__label">{t('password.current')}</span>
            <input className="input" type="password" autoComplete="current-password" autoFocus
              value={password} onChange={(e) => setPassword(e.target.value)} />
          </label>
          <label className="stack">
            <span className="stack__label">{t('login.code')}</span>
            <input className="input tfa__input" autoComplete="one-time-code" maxLength={20}
              value={code} onChange={(e) => setCode(e.target.value)} />
          </label>
          {error && <Alert onClose={() => setError(null)}>{error}</Alert>}
          <div className="account__confirm">
            <button className="btn btn--danger-solid" disabled={busy || !password || !code.trim()}>{t('tfa.turnOff')}</button>
            <button type="button" className="btn btn--ghost" onClick={() => setStep({ kind: 'idle' })}>{t('common.cancel')}</button>
          </div>
        </form>
      ) : (
        <>
          <p className={on ? 'tfa__state is-on' : 'muted'}>{on ? t('tfa.onText') : t('tfa.offText')}</p>
          {error && <Alert onClose={() => setError(null)}>{error}</Alert>}
          {on ? (
            <button type="button" className="btn btn--outline" onClick={() => { setCode(''); setStep({ kind: 'off' }) }}>{t('tfa.turnOffStart')}</button>
          ) : (
            <button type="button" className="btn btn--primary" disabled={busy} onClick={start}>{t('tfa.turnOn')}</button>
          )}
        </>
      )}
    </section>
  )
}
