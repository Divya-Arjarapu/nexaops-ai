import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { fetchAdminMetrics, fetchAuditEvents, type AuditFilters, type AuditPage } from '../api/audit.ts'

const ACTIONS = ['', 'SESSION_START', 'DEMO_SIGN_IN', 'DOCUMENT_UPLOAD', 'DOCUMENT_PROCESSING_STARTED',
  'DOCUMENT_PROCESSING_COMPLETED', 'DOCUMENT_PROCESSING_FAILED', 'DOCUMENT_RETRY', 'DOCUMENT_DELETE', 'RAG_QUERY',
  'SEARCH_QUERY', 'AUTHORIZATION_DENIED', 'AUTHENTICATION_FAILED']

type Metrics = Record<string, unknown>

function asRecord(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null ? value as Record<string, unknown> : {}
}

function numberOrDash(value: unknown): string {
  return typeof value === 'number' || (typeof value === 'string' && value !== '') ? String(value) : '—'
}

export function AuditLog({ onClose }: { onClose: () => void }) {
  const [filters, setFilters] = useState<AuditFilters>({ page: 0, size: 25 })
  const [draft, setDraft] = useState({ actor: '', action: '', outcome: '', from: '', to: '' })
  const [page, setPage] = useState<AuditPage | null>(null)
  const [metrics, setMetrics] = useState<Metrics | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  const load = useCallback(async (active: AuditFilters) => {
    setBusy(true)
    setError('')
    try {
      const [events, summary] = await Promise.all([fetchAuditEvents(active), fetchAdminMetrics()])
      setPage(events)
      setMetrics(summary)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Audit history could not be loaded.')
    } finally {
      setBusy(false)
    }
  }, [])

  useEffect(() => {
    const timeout = window.setTimeout(() => void load(filters), 0)
    return () => window.clearTimeout(timeout)
  }, [filters, load])

  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFilters({
      actor: draft.actor || undefined,
      action: draft.action || undefined,
      outcome: draft.outcome || undefined,
      from: draft.from ? new Date(`${draft.from}T00:00:00`).toISOString() : undefined,
      to: draft.to ? new Date(`${draft.to}T23:59:59`).toISOString() : undefined,
      page: 0,
      size: 25,
    })
  }

  const documents = asRecord(metrics?.documentsByStatus)
  const chunks = asRecord(metrics?.chunks)
  const rag = asRecord(metrics?.ragLatencyLast24hMs)
  const totalPages = page ? Math.max(1, Math.ceil(page.total / page.size)) : 1

  return <section className="audit-log" aria-labelledby="audit-title">
    <div className="semantic-search-heading">
      <div>
        <p className="section-label">ADMINISTRATION</p>
        <h1 id="audit-title">Audit & activity</h1>
        <p>Append-only record of sign-ins, uploads, processing, deletions, AI queries and denied requests. Question and answer text is never stored.</p>
      </div>
      <button className="icon-button" type="button" aria-label="Return to assistant" onClick={onClose}>×</button>
    </div>

    <div className="metric-grid" aria-live="polite">
      <div className="metric-card"><span>Documents ready</span><strong>{numberOrDash(documents.READY ?? 0)}</strong>
        <small>{numberOrDash(documents.FAILED ?? 0)} failed · {numberOrDash((Number(documents.UPLOADED ?? 0) + Number(documents.PROCESSING ?? 0)))} in progress</small></div>
      <div className="metric-card"><span>Embedded passages</span><strong>{numberOrDash(chunks.embedded)}</strong>
        <small>of {numberOrDash(chunks.total)} chunks</small></div>
      <div className="metric-card"><span>Answers (24h)</span><strong>{numberOrDash(rag.answers)}</strong>
        <small>avg {numberOrDash(rag.average)} ms · p95 {numberOrDash(rag.p95)} ms</small></div>
      <div className="metric-card"><span>Denied requests (24h)</span><strong>{numberOrDash(metrics?.deniedRequestsLast24h)}</strong>
        <small>401/403 with a token, by role</small></div>
    </div>

    <form className="audit-filters" onSubmit={apply}>
      <label>Actor<input value={draft.actor} maxLength={100} placeholder="name or account" onChange={(event) => setDraft({ ...draft, actor: event.target.value })} /></label>
      <label>Action<select value={draft.action} onChange={(event) => setDraft({ ...draft, action: event.target.value })}>
        {ACTIONS.map((action) => <option key={action} value={action}>{action || 'All actions'}</option>)}
      </select></label>
      <label>Outcome<select value={draft.outcome} onChange={(event) => setDraft({ ...draft, outcome: event.target.value })}>
        <option value="">All outcomes</option><option>SUCCESS</option><option>FAILURE</option><option>DENIED</option>
      </select></label>
      <label>From<input type="date" value={draft.from} onChange={(event) => setDraft({ ...draft, from: event.target.value })} /></label>
      <label>To<input type="date" value={draft.to} onChange={(event) => setDraft({ ...draft, to: event.target.value })} /></label>
      <button type="submit" disabled={busy}>{busy ? 'Loading…' : 'Apply filters'}</button>
    </form>

    {error && <p role="alert" className="audit-error">{error}</p>}
    {page && page.items.length === 0 && !busy && <p className="empty-history">No audit events match these filters.</p>}
    {page && page.items.length > 0 && <div className="audit-table-wrap">
      <table className="audit-table">
        <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Resource</th><th>Outcome</th><th>Request ID</th></tr></thead>
        <tbody>{page.items.map((event) => <tr key={event.id}>
          <td>{new Date(event.occurredAt).toLocaleString()}</td>
          <td><strong>{event.actor}</strong><small>{event.actorRole}</small></td>
          <td>{event.action}{event.metadata && event.metadata !== '{}' && <small title={event.metadata}>{event.metadata.length > 80 ? `${event.metadata.slice(0, 80)}…` : event.metadata}</small>}</td>
          <td>{event.resourceType ?? '—'}<small>{event.resourceId ?? ''}</small></td>
          <td><span className={`outcome-badge outcome-${event.outcome.toLowerCase()}`}>{event.outcome}</span></td>
          <td><code>{event.requestId ? event.requestId.slice(0, 13) : '—'}</code></td>
        </tr>)}</tbody>
      </table>
    </div>}
    {page && page.total > 0 && <div className="audit-pager">
      <button type="button" disabled={busy || page.page === 0} onClick={() => setFilters({ ...filters, page: page.page - 1 })}>Previous</button>
      <span>Page {page.page + 1} of {totalPages} · {page.total} events</span>
      <button type="button" disabled={busy || page.page + 1 >= totalPages} onClick={() => setFilters({ ...filters, page: page.page + 1 })}>Next</button>
    </div>}
  </section>
}
