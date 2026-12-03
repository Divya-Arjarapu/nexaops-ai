import { PublicClientApplication, type AccountInfo, type Configuration } from '@azure/msal-browser'

const env = import.meta.env
export const entraTenantId = env.VITE_ENTRA_TENANT_ID?.trim() ?? ''
export const entraClientId = env.VITE_ENTRA_CLIENT_ID?.trim() ?? ''
export const entraApiScope = env.VITE_ENTRA_API_SCOPE?.trim() ?? ''
export const entraRedirectUri = env.VITE_ENTRA_REDIRECT_URI?.trim() || window.location.origin
export const entraConfigured = Boolean(entraTenantId && entraClientId && entraApiScope)

const configuration: Configuration = {
  auth: {
    clientId: entraClientId || '00000000-0000-0000-0000-000000000000',
    authority: `https://login.microsoftonline.com/${entraTenantId || 'organizations'}`,
    redirectUri: entraRedirectUri,
  },
  cache: { cacheLocation: 'sessionStorage' },
}

export const msalInstance = new PublicClientApplication(configuration)
export const apiTokenRequest = { scopes: entraApiScope ? [entraApiScope] : [] }

export function selectAccount(accounts: AccountInfo[]): AccountInfo | null {
  return accounts[0] ?? null
}
