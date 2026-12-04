import assert from 'node:assert/strict'
import test from 'node:test'
import { reportApiUnauthorized, setApiUnauthorizedListener } from '../auth/apiToken.ts'
import { listAdminDocuments } from './admin.ts'
import { requestRagAnswer } from './rag.ts'

test('only a 401 response notifies the signed-in shell, and only while a listener is registered', () => {
  let ended = 0
  setApiUnauthorizedListener(() => { ended += 1 })
  for (const status of [200, 400, 403, 404, 500, 503]) reportApiUnauthorized(status)
  assert.equal(ended, 0)
  reportApiUnauthorized(401)
  assert.equal(ended, 1)
  setApiUnauthorizedListener(null)
  reportApiUnauthorized(401)
  assert.equal(ended, 1)
})

test('an expired session on a question or the document list ends the session instead of showing empty data', async () => {
  let ended = 0
  setApiUnauthorizedListener(() => { ended += 1 })
  try {
    const unauthorized: typeof fetch = async () => new Response(null, { status: 401 })
    await assert.rejects(requestRagAnswer({ query: 'Who approves access?', topK: 5 }, unauthorized))
    await assert.rejects(listAdminDocuments('expired-token', unauthorized))
    assert.equal(ended, 2)

    const unavailable: typeof fetch = async () => Response.json({ message: 'Answer generation is unavailable.' }, { status: 503 })
    await assert.rejects(requestRagAnswer({ query: 'Who approves access?', topK: 5 }, unavailable))
    assert.equal(ended, 2)
  } finally {
    setApiUnauthorizedListener(null)
  }
})
