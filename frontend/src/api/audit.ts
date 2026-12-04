import { resolveApiBaseUrl } from './aiHealth.ts'
import { getApiAccessToken, reportApiUnauthorized } from '../auth/apiToken.ts'

export type AuditEvent = {
  id: string
  occurredAt: string
  actor: string
  actorRole: string
  action: string
  resourceType: string | null
  resourceId: string | null
  outcome: 'SUCCESS' | 'FAILURE' | 'DENIED'
  requestId: string | null
  metadata: string | null
}
export type AuditPage = { items: AuditEvent[]; page: number; size: number; total: number }
export type AuditFilters = { actor?: string; action?: string; outcome?: string; from?: string; to?: string; page?: number; size?: number }

export function buildAuditQuery(filters: AuditFilters): string {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(filters)) {
    if (value === undefined || value === null || value === '') continue
    params.set(key, String(value))
  }
  const query = params.toString()
  return query ? `?${query}` : ''
}

export async function fetchAuditEvents(filters: AuditFilters, fetcher: typeof fetch = fetch): Promise<AuditPage> {
  const token = await getApiAccessToken()
  const response = await fetcher(`${resolveApiBaseUrl()}/admin/audit${buildAuditQuery(filters)}`, {
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), Accept: 'application/json' },
    cache: 'no-store',
  })
  reportApiUnauthorized(response.status)
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) {
    const message = typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string'
      ? body.message : `Audit history could not be loaded (HTTP ${response.status}).`
    throw new Error(message)
  }
  if (!isAuditPage(body)) throw new Error('The backend returned an unexpected audit response.')
  return body
}

export async function fetchAdminMetrics(fetcher: typeof fetch = fetch): Promise<Record<string, unknown>> {
  const token = await getApiAccessToken()
  const response = await fetcher(`${resolveApiBaseUrl()}/admin/metrics`, {
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), Accept: 'application/json' },
    cache: 'no-store',
  })
  reportApiUnauthorized(response.status)
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok || typeof body !== 'object' || body === null) {
    throw new Error(`Operational metrics could not be loaded (HTTP ${response.status}).`)
  }
  return body as Record<string, unknown>
}

function isAuditPage(value: unknown): value is AuditPage {
  const row = value as Record<string, unknown> | null
  return typeof row === 'object' && row !== null && Array.isArray(row.items) &&
    typeof row.total === 'number' && row.items.every((item) => {
      const event = item as Record<string, unknown>
      return typeof event.id === 'string' && typeof event.action === 'string' &&
        typeof event.actor === 'string' && typeof event.outcome === 'string' && typeof event.occurredAt === 'string'
    })
}
