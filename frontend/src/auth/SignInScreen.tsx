import { useEffect, useState, type FormEvent } from 'react'
import { demoLogin, fetchAuthOptions, type AuthOptions, type DemoSession } from '../api/auth.ts'

export function SignInScreen({ entraAvailable, onEntraSignIn, onDemoSignedIn, notice }: {
  entraAvailable: boolean
  onEntraSignIn?: () => Promise<void>
  onDemoSignedIn: (session: DemoSession) => void
  notice?: string
}) {
  const [options, setOptions] = useState<AuthOptions | null>(null)
  const [optionsError, setOptionsError] = useState('')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    fetchAuthOptions((input, init) => fetch(input, { ...init, signal: controller.signal }))
      .then((result) => { if (!controller.signal.aborted) setOptions(result) })
      .catch(() => {
        if (!controller.signal.aborted) {
          setOptionsError('The NexaOps backend is waking up or unreachable. Free hosting can take about a minute to start; refresh shortly.')
        }
      })
    return () => controller.abort()
  }, [])

  async function submitDemo(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    try {
      const session = await demoLogin(username.trim(), password)
      setPassword('')
      onDemoSignedIn(session)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Sign-in failed.')
    } finally {
      setBusy(false)
    }
  }

  return <main className="entra-signin">
    <section aria-labelledby="signin-title">
      <span className="brand-mark">N</span>
      <h1 id="signin-title">Sign in to NexaOps AI</h1>
      <p>Secure knowledge copilot: answers are grounded in your company documents, with sources.</p>
      {notice && <p role="status" className="signin-notice">{notice}</p>}
      {entraAvailable && <>
        <button type="button" className="signin-primary" onClick={() => void onEntraSignIn?.().catch((failure: unknown) =>
          setError(failure instanceof Error ? failure.message : 'Microsoft sign-in could not start.'))}>
          Sign in with Microsoft
        </button>
        <p className="signin-hint">Company accounts (Microsoft Entra ID, single tenant). Your role comes from the app roles assigned to you.</p>
      </>}
      {optionsError && <p role="alert" className="signin-error">{optionsError}</p>}
      {options?.demoEnabled && <form className="demo-signin" onSubmit={(event) => void submitDemo(event)}>
        <div className="demo-signin-heading">
          <strong>{entraAvailable ? 'Demo access' : 'Sign in'}</strong>
          <span className="demo-badge">DEMO ACCOUNTS</span>
        </div>
        <p className="signin-hint">{entraAvailable
          ? 'For portfolio reviewers outside the company tenant. Demo credentials are listed in the project README.'
          : 'Use the Member or Admin account provided for this demo.'}</p>
        <label>Username<input autoComplete="username" value={username} onChange={(event) => setUsername(event.target.value)} required maxLength={128} /></label>
        <label>Password<input type="password" autoComplete="current-password" value={password} onChange={(event) => setPassword(event.target.value)} required maxLength={256} /></label>
        <button type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Sign in with demo account'}</button>
      </form>}
      {options && !options.demoEnabled && !entraAvailable && <p role="alert" className="signin-error">No sign-in method is configured for this deployment.</p>}
      {error && <p role="alert" className="signin-error">{error}</p>}
    </section>
  </main>
}
