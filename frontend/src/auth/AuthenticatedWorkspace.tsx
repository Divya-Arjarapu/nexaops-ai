import { useEffect, useState } from 'react'
import { InteractionRequiredAuthError } from '@azure/msal-browser'
import { useMsal } from '@azure/msal-react'
import App from '../App.tsx'
import { configureApiTokenProvider } from './apiToken.ts'
import { apiTokenRequest, selectAccount } from './entra.ts'

export function AuthenticatedWorkspace() {
  const { instance, accounts } = useMsal()
  const [account, setAccount] = useState(() => selectAccount(accounts))
  const [authError, setAuthError] = useState('')

  useEffect(() => {
    const selected = selectAccount(accounts)
    setAccount(selected)
    if (selected) instance.setActiveAccount(selected)
    configureApiTokenProvider(async () => {
      const active = instance.getActiveAccount() ?? selected
      if (!active) return null
      try {
        const response = await instance.acquireTokenSilent({ ...apiTokenRequest, account: active })
        return response.accessToken
      } catch (error) {
        if (error instanceof InteractionRequiredAuthError) {
          await instance.acquireTokenRedirect({ ...apiTokenRequest, account: active })
          return null
        }
        throw error
      }
    })
    return () => configureApiTokenProvider(null)
  }, [accounts, instance])

  if (!account) {
    return <main className="entra-signin"><section><span className="brand-mark">N</span><h1>Sign in to NexaOps AI</h1>
      <p>Use your company Microsoft Entra account to access the knowledge workspace.</p>
      {authError && <p role="alert">{authError}</p>}
      <button onClick={() => void instance.loginRedirect(apiTokenRequest).catch((error: unknown) =>
        setAuthError(error instanceof Error ? error.message : 'Sign-in could not start.'))}>Sign in with Microsoft</button>
    </section></main>
  }

  const claims = account.idTokenClaims as { roles?: unknown } | undefined
  const roles = Array.isArray(claims?.roles) ? claims.roles.filter((role): role is string => typeof role === 'string') : []
  return <App onSignOut={() => { configureApiTokenProvider(null); void instance.logoutRedirect({ account }) }}
    signedInAs={account.name ?? account.username} roles={roles} />
}
