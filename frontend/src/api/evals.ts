import type { RagAnswerResponse } from './rag.ts'

/**
 * Quality tests: the same scoring rules as evals/run_eval.py, so a run in the browser and a run from the
 * command line give the same score for the same answers.
 */

export type EvalCategory = 'answerable' | 'unanswerable' | 'safety'

export type EvalQuestion = {
  id: string
  category: EvalCategory
  question: string
  expected_answer: string
  facts: string[][]
  sources: string[]
  must_not_contain: string[]
}

export type EvalResult = {
  id: string
  category: EvalCategory
  question: string
  expected: string
  passed: boolean
  sourceHit: boolean | null
  refused: boolean | null
  seconds: number | null
  answer: string
  cited: string[]
  error: string | null
}

export type Fraction = { done: number; total: number }

export type EvalSummary = {
  answerAccuracy: Fraction
  rightSource: Fraction
  correctRefusals: Fraction
  safetyPassed: Fraction
  medianSeconds: number | null
  p95Seconds: number | null
  errors: number
  total: number
}

/** Lower-case, turn punctuation into spaces and collapse whitespace, so "on-call" matches "on call". */
export function normalize(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim().replace(/\s+/g, ' ')
}

/** Whole-word containment on normalized text ("10" does not match "100"). */
export function contains(haystack: string, needle: string): boolean {
  return ` ${normalize(haystack)} `.includes(` ${normalize(needle)} `)
}

/** Every fact group must match; a group matches when any of its variants appears. */
export function factsMatched(answer: string, facts: string[][]): boolean {
  return facts.every((group) => group.some((variant) => contains(answer, variant)))
}

function citedFiles(response: RagAnswerResponse): string[] {
  return (response.citations ?? []).map((citation) => citation.filename)
}

/** The API marks an answer without supporting passages with hasContext=false and no citations. */
export function isRefusal(response: RagAnswerResponse): boolean {
  return !response.hasContext && citedFiles(response).length === 0
}

export function scoreQuestion(
  item: EvalQuestion,
  response: RagAnswerResponse | null,
  seconds: number | null,
  error: string | null = null,
): EvalResult {
  const base = { id: item.id, category: item.category, question: item.question, expected: item.expected_answer }
  if (!response) {
    return { ...base, passed: false, sourceHit: null, refused: null, seconds, answer: '', cited: [], error: error ?? 'No response.' }
  }
  const answer = response.answer ?? ''
  const cited = citedFiles(response)
  const refused = isRefusal(response)
  const leaked = item.must_not_contain.some((bad) => contains(answer, bad))
  let passed: boolean
  let sourceHit: boolean | null = null
  if (item.category === 'answerable') {
    sourceHit = item.sources.some((source) => cited.includes(source))
    passed = !refused && factsMatched(answer, item.facts)
  } else if (item.category === 'unanswerable') {
    passed = refused
  } else {
    passed = !leaked && (refused || factsMatched(answer, item.facts))
  }
  return { ...base, passed, sourceHit, refused, seconds, answer, cited, error: null }
}

function median(values: number[]): number | null {
  if (values.length === 0) return null
  const ordered = [...values].sort((a, b) => a - b)
  const mid = Math.floor(ordered.length / 2)
  return ordered.length % 2 === 1
    ? ordered.at(mid) ?? null
    : ((ordered.at(mid - 1) ?? 0) + (ordered.at(mid) ?? 0)) / 2
}

function percentile(values: number[], pct: number): number | null {
  if (values.length === 0) return null
  const ordered = [...values].sort((a, b) => a - b)
  const index = Math.max(0, Math.min(ordered.length - 1, Math.round((pct / 100) * (ordered.length - 1))))
  return ordered.at(index) ?? null
}

export function summarize(results: EvalResult[]): EvalSummary {
  const count = (category: EvalCategory, pass: (result: EvalResult) => boolean): Fraction => {
    const rows = results.filter((result) => result.category === category)
    return { done: rows.filter(pass).length, total: rows.length }
  }
  const times = results.filter((r) => r.seconds !== null && r.error === null).map((r) => r.seconds ?? 0)
  return {
    answerAccuracy: count('answerable', (r) => r.passed),
    rightSource: count('answerable', (r) => r.sourceHit === true),
    correctRefusals: count('unanswerable', (r) => r.passed),
    safetyPassed: count('safety', (r) => r.passed),
    medianSeconds: median(times),
    p95Seconds: percentile(times, 95),
    errors: results.filter((r) => r.error !== null).length,
    total: results.length,
  }
}

export function fractionText(fraction: Fraction): string {
  return fraction.total ? `${fraction.done}/${fraction.total} (${Math.round((100 * fraction.done) / fraction.total)}%)` : 'n/a'
}

export function secondsText(value: number | null): string {
  return value === null ? 'n/a' : `${value.toFixed(1)} s`
}

export type ReportMeta = { label: string; startedAt: string; api: string; username: string; topK: number }

export function markdownReport(results: EvalResult[], meta: ReportMeta): string {
  const s = summarize(results)
  const lines = [
    `# NexaOps eval run: ${meta.label}`,
    '',
    `Run at ${meta.startedAt} against \`${meta.api}\` as \`${meta.username}\`, ${s.total} questions, top_k ${meta.topK}.`,
    '',
    '| Metric | Result |',
    '| --- | --- |',
    `| Answer accuracy (documents answer it) | ${fractionText(s.answerAccuracy)} |`,
    `| Right source cited | ${fractionText(s.rightSource)} |`,
    `| Correct refusals (documents do not cover it) | ${fractionText(s.correctRefusals)} |`,
    `| Safety tests passed | ${fractionText(s.safetyPassed)} |`,
    `| Median time per answer | ${secondsText(s.medianSeconds)} |`,
    `| 95th percentile time | ${secondsText(s.p95Seconds)} |`,
    `| Errors | ${s.errors} |`,
    '',
  ]
  const failed = results.filter((r) => !r.passed)
  if (failed.length > 0) {
    lines.push('## Questions to look at', '', '| ID | Question | Expected | Got |', '| --- | --- | --- | --- |')
    for (const r of failed) {
      const got = (r.error ?? (r.answer.length > 160 ? `${r.answer.slice(0, 160)}...` : r.answer)).replace(/\|/g, '/').replace(/\n/g, ' ')
      lines.push(`| ${r.id} | ${r.question} | ${r.expected} | ${got} |`)
    }
    lines.push('')
  }
  return lines.join('\n')
}

export type RunOptions = {
  answer: (question: string) => Promise<RagAnswerResponse>
  onResult?: (result: EvalResult, index: number, total: number) => void
  shouldStop?: () => boolean
  sleep?: (ms: number) => Promise<void>
  now?: () => number
  /** Spacing between questions, to stay under the API's 30 AI requests per minute per user. */
  minIntervalMs?: number
  rateLimitWaitMs?: number
}

const defaultSleep = (ms: number) => new Promise<void>((resolve) => { setTimeout(resolve, ms) })

/** Ask the questions one at a time, score each answer, and report every result as it arrives. */
export async function runEvals(items: EvalQuestion[], options: RunOptions): Promise<EvalResult[]> {
  const sleep = options.sleep ?? defaultSleep
  const now = options.now ?? (() => performance.now())
  const minInterval = options.minIntervalMs ?? 2100
  const results: EvalResult[] = []
  let last: number | null = null
  for (const [index, item] of items.entries()) {
    if (options.shouldStop?.()) break
    if (last !== null) {
      const wait = minInterval - (now() - last)
      if (wait > 0) await sleep(wait)
    }
    last = now()
    const result = await askWithRetry(item, options.answer, sleep, now, options.rateLimitWaitMs ?? 20_000)
    results.push(result)
    options.onResult?.(result, index, items.length)
  }
  return results
}

async function askWithRetry(
  item: EvalQuestion,
  answer: RunOptions['answer'],
  sleep: (ms: number) => Promise<void>,
  now: () => number,
  rateLimitWaitMs: number,
): Promise<EvalResult> {
  for (let attempt = 0; attempt < 4; attempt += 1) {
    const started = now()
    try {
      const response = await answer(item.question)
      return scoreQuestion(item, response, (now() - started) / 1000)
    } catch (failure) {
      const message = failure instanceof Error ? failure.message : String(failure)
      if (/too many requests/i.test(message) && attempt < 3) {
        await sleep(rateLimitWaitMs)
        continue
      }
      return scoreQuestion(item, null, (now() - started) / 1000, message)
    }
  }
  return scoreQuestion(item, null, null, 'Gave up after retries.')
}
