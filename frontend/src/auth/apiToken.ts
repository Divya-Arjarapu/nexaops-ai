let tokenProvider: (() => Promise<string | null>) | null = null

export function configureApiTokenProvider(provider: (() => Promise<string | null>) | null): void {
  tokenProvider = provider
}

export async function getApiAccessToken(): Promise<string | null> {
  return tokenProvider ? tokenProvider() : null
}
