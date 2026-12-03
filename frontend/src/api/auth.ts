import { resolveApiBaseUrl } from './aiHealth.ts'

export type AuthMethod = 'ENTRA' | 'DEMO' | 'LEGACY'
export type AuthOptions = { demoEnabled: boolean; entraConfigured: boolean }
export type CurrentUser = { displayName: string; authMethod: AuthMethod; roles: string[] }
export type DemoSession = { token: string; expiresAt: string; username: string; displayName: string; roles: string[] }

export class AuthApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.name = 'AuthApiError'
    this.status = status
  }
}

export async function fetchAuthOptions(fetcher: typeof fetch = fetch): Promise<AuthOptions> {
  const response = await fetcher(`${resolveApiBaseUrl()}/auth/options`, { headers: { Accept: 'application/json' } })
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok || !isAuthOptions(body)) throw new AuthApiError(response.status, 'Sign-in options are unavailable.')
  return body
}

export async function demoLogin(username: string, password: string, fetcher: typeof fetch = fetch): Promise<DemoSession> {
  const response = await fetcher(`${resolveApiBaseUrl()}/auth/demo/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ username, password }),
  })
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) throw new AuthApiError(response.status, messageOf(body, `Sign-in failed (HTTP ${response.status}).`))
  if (!isDemoSession(body)) throw new AuthApiError(502, 'The backend returned an unexpected sign-in response.')
  return body
}

export async function demoLogout(token: string, fetcher: typeof fetch = fetch): Promise<void> {
  await fetcher(`${resolveApiBaseUrl()}/auth/demo/logout`, {
    method: 'POST', headers: { Authorization: `Bearer ${token}` },
  }).catch(() => undefined)
}

/** Roles shown in the UI always come from the backend's verified view of the caller, never from the browser. */
export async function fetchCurrentUser(token: string | null, fetcher: typeof fetch = fetch): Promise<CurrentUser> {
  const response = await fetcher(`${resolveApiBaseUrl()}/me`, {
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), Accept: 'application/json' },
    cache: 'no-store',
  })
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) throw new AuthApiError(response.status, messageOf(body, `Your session could not be verified (HTTP ${response.status}).`))
  if (!isCurrentUser(body)) throw new AuthApiError(502, 'The backend returned an unexpected user profile.')
  return body
}

function messageOf(body: unknown, fallback: string): string {
  return typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string'
    ? body.message : fallback
}

function isAuthOptions(value: unknown): value is AuthOptions {
  const row = value as Record<string, unknown> | null
  return typeof row === 'object' && row !== null && typeof row.demoEnabled === 'boolean' &&
    typeof row.entraConfigured === 'boolean'
}

function isStringArray(value: unknown): value is string[] {
  return Array.isArray(value) && value.every((item) => typeof item === 'string')
}

function isDemoSession(value: unknown): value is DemoSession {
  const row = value as Record<string, unknown> | null
  return typeof row === 'object' && row !== null && typeof row.token === 'string' &&
    typeof row.expiresAt === 'string' && typeof row.username === 'string' &&
    typeof row.displayName === 'string' && isStringArray(row.roles)
}

function isCurrentUser(value: unknown): value is CurrentUser {
  const row = value as Record<string, unknown> | null
  return typeof row === 'object' && row !== null && typeof row.displayName === 'string' &&
    (row.authMethod === 'ENTRA' || row.authMethod === 'DEMO' || row.authMethod === 'LEGACY') &&
    isStringArray(row.roles)
}
