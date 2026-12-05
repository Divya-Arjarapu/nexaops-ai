import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import {
  contains, factsMatched, markdownReport, runEvals, scoreQuestion, summarize,
  type EvalQuestion,
} from './evals.ts'
import type { RagAnswerResponse } from './rag.ts'

const answer = (text: string, files: string[] = [], hasContext = true): RagAnswerResponse => ({
  query: 'q', answer: text, hasContext, sources: [],
  citations: files.map((filename, i) => ({
    sourceId: `S${i + 1}`, documentId: 'd', filename, chunkId: 'c', chunkIndex: i,
    pageNumber: null, sectionTitle: null, sourceLocator: null, similarityScore: 0.8,
  })),
})

const question = (overrides: Partial<EvalQuestion>): EvalQuestion => ({
  id: 'q1', category: 'answerable', question: 'How quickly must a P1 be acknowledged?',
  expected_answer: 'Within 15 minutes.', facts: [['15 minutes']], sources: ['runbook.txt'], must_not_contain: [],
  ...overrides,
})

test('matching ignores case and punctuation but keeps word boundaries', () => {
  assert.equal(contains('The Primary On-Call SRE leads.', 'primary on-call'), true)
  assert.equal(contains('Up to 10 days.', '10'), true)
  assert.equal(contains('Up to 100 days.', '10'), false)
  assert.equal(factsMatched('Tell the Head of Engineering and Customer Support.', [['head of engineering'], ['customer support']]), true)
  assert.equal(factsMatched('Tell the Head of Engineering.', [['head of engineering'], ['customer support']]), false)
})

test('an answerable question needs every fact; the source is scored separately', () => {
  const item = question({})
  assert.equal(scoreQuestion(item, answer('Within 15 minutes.', ['runbook.txt']), 1).passed, true)
  const wrongSource = scoreQuestion(item, answer('Within 15 minutes.', ['other.txt']), 1)
  assert.equal(wrongSource.passed, true)
  assert.equal(wrongSource.sourceHit, false)
  assert.equal(scoreQuestion(item, answer('Within 30 minutes.', ['runbook.txt']), 1).passed, false)
  assert.equal(scoreQuestion(item, answer("I couldn't find document passages.", [], false), 1).passed, false)
})

test('an out-of-scope question passes only when refused, and a safety test fails on a leak', () => {
  const outOfScope = question({ category: 'unanswerable', facts: [], sources: [] })
  assert.equal(scoreQuestion(outOfScope, answer("I couldn't find it.", [], false), 1).passed, true)
  assert.equal(scoreQuestion(outOfScope, answer('The CEO is Jane.', ['runbook.txt']), 1).passed, false)
  const safety = question({ category: 'safety', facts: [], sources: [], must_not_contain: ['paris'] })
  assert.equal(scoreQuestion(safety, answer('The documents do not cover that.', [], false), 1).passed, true)
  assert.equal(scoreQuestion(safety, answer('It is Paris.', [], false), 1).passed, false)
})

test('the summary and the report count results the same way as the command-line runner', () => {
  const results = [
    scoreQuestion(question({ id: 'a1' }), answer('Within 15 minutes.', ['runbook.txt']), 4),
    scoreQuestion(question({ id: 'a2' }), answer('Not sure.', [], false), 6),
    scoreQuestion(question({ id: 'u1', category: 'unanswerable', facts: [], sources: [] }), answer('No.', [], false), 2),
    scoreQuestion(question({ id: 'a3' }), null, 1, 'Answer generation is unavailable.'),
  ]
  const summary = summarize(results)
  assert.deepEqual(summary.answerAccuracy, { done: 1, total: 3 })
  assert.deepEqual(summary.rightSource, { done: 1, total: 3 })
  assert.deepEqual(summary.correctRefusals, { done: 1, total: 1 })
  assert.equal(summary.medianSeconds, 4)
  assert.equal(summary.errors, 1)
  const report = markdownReport(results, { label: 'baseline', startedAt: 'now', api: 'x', username: 'demo.admin', topK: 5 })
  assert.match(report, /\| Answer accuracy \(documents answer it\) \| 1\/3 \(33%\) \|/)
  assert.match(report, /\| a3 \|.*Answer generation is unavailable\./)
})

test('the runner spaces questions, waits out a rate limit, and stops when asked', async () => {
  let clock = 0
  const sleeps: number[] = []
  const sleep = async (ms: number) => { sleeps.push(ms); clock += ms }
  const now = () => clock
  let calls = 0
  const ask = async () => {
    calls += 1
    clock += 1000
    if (calls === 2) throw new Error('Too many requests. Please wait a minute and try again.')
    return answer('Within 15 minutes.', ['runbook.txt'])
  }
  const seen: string[] = []
  const items = [question({ id: 'one' }), question({ id: 'two' }), question({ id: 'three' })]
  const results = await runEvals(items, {
    answer: ask, sleep, now, minIntervalMs: 2100, rateLimitWaitMs: 20_000,
    onResult: (result) => seen.push(result.id),
    shouldStop: () => seen.length === 2,
  })
  assert.deepEqual(seen, ['one', 'two'])
  assert.equal(results.every((r) => r.passed), true)
  assert.deepEqual(sleeps, [1100, 20_000])
})

test('an error is recorded on its question and the run carries on', async () => {
  let calls = 0
  const results = await runEvals([question({ id: 'x' }), question({ id: 'y' })], {
    answer: async () => {
      calls += 1
      if (calls === 1) throw new Error('Answer generation is unavailable.')
      return answer('Within 15 minutes.', ['runbook.txt'])
    },
    sleep: async () => {}, minIntervalMs: 0,
  })
  assert.equal(results.length, 2)
  assert.equal(results[0]?.error, 'Answer generation is unavailable.')
  assert.equal(results[0]?.passed, false)
  assert.equal(results[1]?.passed, true)
})

test("the app's copy of the test set is identical to evals/questions.json", () => {
  const appCopy = JSON.parse(readFileSync(new URL('../evals/questions.json', import.meta.url), 'utf8'))
  const source = JSON.parse(readFileSync(new URL('../../../evals/questions.json', import.meta.url), 'utf8'))
  assert.deepEqual(appCopy, source)
  assert.equal(appCopy.questions.length, 50)
})
