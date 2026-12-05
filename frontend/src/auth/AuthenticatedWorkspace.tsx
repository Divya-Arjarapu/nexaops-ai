import { useEffect, useState } from 'react'
import { InteractionRequiredAuthError, type AccountInfo } from '@azure/msal-browser'
import { useMsal } from '@azure/msal-react'
import App from '../App.tsx'
import { fetchCurrentUser, type CurrentUser } from '../api/auth.ts'
import { configureApiTokenProvider, getApiAccessToken } from './apiToken.ts'
import { apiTokenRequest } from './entra.ts'

/**
 * Entra-signed-in workspace. API calls use an access token for the NexaOps API scope (not the ID token).
 * App roles are defined on the API registration, so they appear in the access token, not in the SPA's ID token:
 * the UI therefore asks the backend (/api/me) which roles it verified.
 */
export function AuthenticatedWorkspace({ account }: { account: AccountInfo }) {
  const { instance } = useMsal()
  const [user, setUser] = useState<CurrentUser | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    instance.setActiveAccount(account)
    configureApiTokenProvider(async () => {
      try {
        const response = await instance.acquireTokenSilent({ ...apiTokenRequest, account })
        return response.accessToken
      } catch (failure) {
        if (failure instanceof InteractionRequiredAuthError) {
          await instance.acquireTokenRedirect({ ...apiTokenRequest, account })
          return null
        }
        throw failure
      }
    })
    let cancelled = false
    void getApiAccessToken()
      .then((token) => fetchCurrentUser(token))
      .then((profile) => { if (!cancelled) setUser(profile) })
      .catch((failure: unknown) => {
        if (!cancelled) setError(failure instanceof Error ? failure.message : 'Your session could not be verified.')
      })
    return () => {
      cancelled = true
      configureApiTokenProvider(null)
    }
  }, [account, instance])

  function signOut() {
    configureApiTokenProvider(null)
    void instance.logoutRedirect({ account })
  }

  if (error) {
    return <main className="entra-signin"><section><span className="brand-mark">N</span><h1>Access check failed</h1>
      <p role="alert">{error}</p>
      <p className="signin-hint">If you signed in successfully but see this, ask an administrator to assign you the Member or Admin app role.</p>
      <button type="button" onClick={signOut}>Sign out</button></section></main>
  }
  if (!user) return <main className="entra-signin"><section><span className="brand-mark">N</span><p role="status">Verifying your access…</p></section></main>
  return <App onSignOut={signOut} signedInAs={user.displayName} roles={user.roles} authMethod={user.authMethod} />
}
