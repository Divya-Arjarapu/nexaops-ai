let tokenProvider: (() => Promise<string | null>) | null = null
let unauthorizedListener: (() => void) | null = null

export function configureApiTokenProvider(provider: (() => Promise<string | null>) | null): void {
  tokenProvider = provider
}

export async function getApiAccessToken(): Promise<string | null> {
  return tokenProvider ? tokenProvider() : null
}

/**
 * The signed-in shell registers a listener so that a 401 from the API (an expired session, or a free-tier server
 * that restarted and forgot its sessions) returns the user to the sign-in page instead of showing empty data.
 */
export function setApiUnauthorizedListener(listener: (() => void) | null): void {
  unauthorizedListener = listener
}

/** API clients pass every response status here; only 401 notifies the listener. */
export function reportApiUnauthorized(status: number): void {
  if (status === 401) unauthorizedListener?.()
}
