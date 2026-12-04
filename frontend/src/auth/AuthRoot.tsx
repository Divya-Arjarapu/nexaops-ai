import { useCallback, useEffect, useState } from 'react'
import { InteractionStatus } from '@azure/msal-browser'
import { MsalProvider, useMsal } from '@azure/msal-react'
import App from '../App.tsx'
import { demoLogout, fetchCurrentUser, type CurrentUser, type DemoSession } from '../api/auth.ts'
import { configureApiTokenProvider, setApiUnauthorizedListener } from './apiToken.ts'
import { AuthenticatedWorkspace } from './AuthenticatedWorkspace.tsx'
import { clearDemoSession, loadDemoSession, saveDemoSession } from './demoSession.ts'
import { apiTokenRequest, entraConfigured, msalInstance } from './entra.ts'
import { SignInScreen } from './SignInScreen.tsx'

export function AuthRoot() {
  return entraConfigured
    ? <MsalProvider instance={msalInstance}><EntraAndDemoGate /></MsalProvider>
    : <DemoGate />
}

function EntraAndDemoGate() {
  const { instance, accounts, inProgress } = useMsal()
  const [demo, setDemo] = useState<DemoSession | null>(() => loadDemoSession())
  const [notice, setNotice] = useState('')
  const ended = useCallback((message: string) => { clearDemoSession(); setDemo(null); setNotice(message) }, [])
  if (demo) return <DemoWorkspace session={demo} onEnded={ended} />
  const account = accounts[0] ?? null
  if (account) return <AuthenticatedWorkspace account={account} />
  if (inProgress !== InteractionStatus.None) {
    return <main className="entra-signin"><section><span className="brand-mark">N</span><p role="status">Completing Microsoft sign-in…</p></section></main>
  }
  return <SignInScreen entraAvailable notice={notice}
    onEntraSignIn={() => instance.loginRedirect(apiTokenRequest)}
    onDemoSignedIn={(session) => { saveDemoSession(session); setDemo(session) }} />
}

function DemoGate() {
  const [demo, setDemo] = useState<DemoSession | null>(() => loadDemoSession())
  const [notice, setNotice] = useState('')
  const ended = useCallback((message: string) => { clearDemoSession(); setDemo(null); setNotice(message) }, [])
  if (demo) return <DemoWorkspace session={demo} onEnded={ended} />
  return <SignInScreen entraAvailable={false} notice={notice}
    onDemoSignedIn={(session) => { saveDemoSession(session); setDemo(session) }} />
}

function DemoWorkspace({ session, onEnded }: { session: DemoSession; onEnded: (message: string) => void }) {
  const [user, setUser] = useState<CurrentUser | null>(null)

  useEffect(() => {
    const sessionEnded = 'Your demo session ended (the free server may have restarted). Please sign in again.'
    configureApiTokenProvider(async () => session.token)
    // Any 401 from the API means this session is gone (for example after the free server slept and restarted).
    setApiUnauthorizedListener(() => onEnded(sessionEnded))
    let cancelled = false
    void fetchCurrentUser(session.token)
      .then((profile) => { if (!cancelled) setUser(profile) })
      .catch(() => { if (!cancelled) onEnded(sessionEnded) })
    return () => {
      cancelled = true
      setApiUnauthorizedListener(null)
      configureApiTokenProvider(null)
    }
  }, [session, onEnded])

  if (!user) return <main className="entra-signin"><section><span className="brand-mark">N</span><p role="status">Verifying your access…</p></section></main>
  return <App signedInAs={`${user.displayName} · demo`} roles={user.roles} authMethod={user.authMethod}
    onSignOut={() => { void demoLogout(session.token); onEnded('You have signed out.') }} />
}
