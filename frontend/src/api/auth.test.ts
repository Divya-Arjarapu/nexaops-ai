import assert from 'node:assert/strict'
import test from 'node:test'
import { AuthApiError, demoLogin, fetchAuthOptions, fetchCurrentUser } from './auth.ts'
import { buildAuditQuery, fetchAuditEvents } from './audit.ts'
import { configureApiTokenProvider } from '../auth/apiToken.ts'
import { clearDemoSession, loadDemoSession, saveDemoSession } from '../auth/demoSession.ts'

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

test('reads public sign-in options', async () => {
  const options = await fetchAuthOptions(async (input) => {
    assert.equal(String(input), '/api/auth/options')
    return jsonResponse(200, { demoEnabled: true, entraConfigured: false })
  })
  assert.deepEqual(options, { demoEnabled: true, entraConfigured: false })
})

test('demo login posts credentials once and surfaces backend errors without echoing the password', async () => {
  const session = await demoLogin('demo.member', 'member-password-123', async (input, init) => {
    assert.equal(String(input), '/api/auth/demo/login')
    assert.equal(init?.method, 'POST')
    return jsonResponse(200, { token: 'demo_abc', expiresAt: '2099-01-01T00:00:00Z', username: 'demo.member', displayName: 'Demo Member', roles: ['MEMBER'] })
  })
  assert.equal(session.roles[0], 'MEMBER')
  await assert.rejects(
    demoLogin('demo.member', 'wrong-password', async () => jsonResponse(401, { message: 'The username or password is incorrect.' })),
    (error: unknown) => error instanceof AuthApiError && error.status === 401 && !error.message.includes('wrong-password'),
  )
})

test('current user comes from the backend with the bearer token, never from browser claims', async () => {
  const user = await fetchCurrentUser('demo_abc', async (_input, init) => {
    assert.equal(new Headers(init?.headers).get('Authorization'), 'Bearer demo_abc')
    return jsonResponse(200, { displayName: 'Demo Admin', authMethod: 'DEMO', roles: ['ADMIN'] })
  })
  assert.deepEqual(user.roles, ['ADMIN'])
  await assert.rejects(fetchCurrentUser(null, async () => jsonResponse(401, {})), (error: unknown) =>
    error instanceof AuthApiError && error.status === 401)
  await assert.rejects(fetchCurrentUser('t', async () => jsonResponse(200, { displayName: 'x', authMethod: 'ROOT', roles: [] })))
})

test('audit query omits empty filters and the request carries the configured token', async () => {
  assert.equal(buildAuditQuery({ actor: '', action: 'RAG_QUERY', page: 0, size: 25 }), '?action=RAG_QUERY&page=0&size=25')
  configureApiTokenProvider(async () => 'admin-token')
  const page = await fetchAuditEvents({ outcome: 'DENIED' }, async (input, init) => {
    assert.equal(String(input), '/api/admin/audit?outcome=DENIED')
    assert.equal(new Headers(init?.headers).get('Authorization'), 'Bearer admin-token')
    return jsonResponse(200, { items: [{ id: '1', occurredAt: '2026-12-03T10:00:00Z', actor: 'Demo Member (demo.member)', actorRole: 'MEMBER', action: 'AUTHORIZATION_DENIED', resourceType: 'API', resourceId: '/api/admin/audit', outcome: 'DENIED', requestId: 'r-1', metadata: '{}' }], page: 0, size: 25, total: 1 })
  })
  configureApiTokenProvider(null)
  assert.equal(page.items[0].outcome, 'DENIED')
  await assert.rejects(fetchAuditEvents({}, async () => jsonResponse(403, { message: 'Forbidden' })), /Forbidden/)
})

test('demo session storage drops expired sessions', () => {
  const values = new Map<string, string>()
  const storage = {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => { values.set(key, value) },
    removeItem: (key: string) => { values.delete(key) },
  } as unknown as Storage
  saveDemoSession({ token: 'demo_x', expiresAt: '2026-12-03T10:00:00Z', username: 'u', displayName: 'U', roles: ['MEMBER'] }, storage)
  assert.equal(loadDemoSession(storage, Date.parse('2026-12-03T09:00:00Z'))?.token, 'demo_x')
  assert.equal(loadDemoSession(storage, Date.parse('2026-12-03T11:00:00Z')), null)
  assert.equal(values.size, 0)
  clearDemoSession(storage)
})
