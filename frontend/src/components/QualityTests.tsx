import { useEffect, useRef, useState } from 'react'
import testSet from '../evals/questions.json'
import { resolveApiBaseUrl } from '../api/aiHealth.ts'
import {
  fractionText,
  markdownReport,
  runEvals,
  secondsText,
  summarize,
  type EvalQuestion,
  type EvalResult,
  type EvalSummary,
} from '../api/evals.ts'
import { requestRagAnswer } from '../api/rag.ts'

const QUESTIONS = testSet.questions as EvalQuestion[]
const QUICK_RUN = 5
const HISTORY_KEY = 'nexaops.qualityRuns'

type HistoryEntry = { label: string; finishedAt: string; questions: number; summary: EvalSummary }

function loadHistory(): HistoryEntry[] {
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(HISTORY_KEY) ?? '[]')
    return Array.isArray(parsed) ? parsed as HistoryEntry[] : []
  } catch {
    return []
  }
}

function saveHistory(entries: HistoryEntry[]): void {
  try {
    localStorage.setItem(HISTORY_KEY, JSON.stringify(entries))
  } catch {
    // Storage can be blocked (private mode): earlier runs then stay in memory only.
  }
}

function shorten(text: string, length = 180): string {
  return text.length > length ? `${text.slice(0, length)}…` : text
}

export function QualityTests({ onClose, username }: { onClose: () => void; username: string }) {
  const [label, setLabel] = useState('baseline')
  const [results, setResults] = useState<EvalResult[]>([])
  const [total, setTotal] = useState(0)
  const [running, setRunning] = useState(false)
  const [stopping, setStopping] = useState(false)
  const [onlyFailed, setOnlyFailed] = useState(false)
  const [history, setHistory] = useState<HistoryEntry[]>(loadHistory)
  const stopRef = useRef(false)
  const startedAtRef = useRef('')

  // Leaving the page stops the run, so no questions keep going in the background.
  useEffect(() => () => { stopRef.current = true }, [])

  async function start(count: number) {
    const items = QUESTIONS.slice(0, count)
    stopRef.current = false
    startedAtRef.current = new Date().toLocaleString()
    setResults([])
    setTotal(items.length)
    setOnlyFailed(false)
    setRunning(true)
    setStopping(false)
    const finished = await runEvals(items, {
      answer: (question) => requestRagAnswer({ query: question, topK: 5 }),
      onResult: (result) => setResults((current) => [...current, result]),
      shouldStop: () => stopRef.current,
    })
    setRunning(false)
    setStopping(false)
    if (finished.length === 0) return
    const entry: HistoryEntry = {
      label: label.trim() || 'baseline',
      finishedAt: new Date().toLocaleString(),
      questions: finished.length,
      summary: summarize(finished),
    }
    setHistory((current) => {
      const next = [entry, ...current].slice(0, 10)
      saveHistory(next)
      return next
    })
  }

  function stop() {
    stopRef.current = true
    setStopping(true)
  }

  function downloadReport() {
    const report = markdownReport(results, {
      label: label.trim() || 'baseline',
      startedAt: startedAtRef.current,
      api: resolveApiBaseUrl(),
      username,
      topK: 5,
    })
    const url = URL.createObjectURL(new Blob([report], { type: 'text/markdown' }))
    const link = document.createElement('a')
    link.href = url
    link.download = `nexaops-quality-${new Date().toISOString().slice(0, 16).replace(/[:T]/g, '-')}.md`
    link.click()
    URL.revokeObjectURL(url)
  }

  const summary = summarize(results)
  const failedCount = results.filter((result) => !result.passed).length
  const shown = onlyFailed ? results.filter((result) => !result.passed) : results
  const firstError = results.find((result) => result.error)?.error

  return <section className="audit-log quality-tests" aria-labelledby="quality-title">
    <div className="semantic-search-heading">
      <div>
        <p className="section-label">ADMINISTRATION</p>
        <h1 id="quality-title">Quality tests</h1>
        <p>Ask {QUESTIONS.length} test questions about the sample documents and score every answer: the right answer, the right source, and a clear refusal when the documents do not cover the question.</p>
      </div>
      <button className="icon-button" type="button" aria-label="Return to assistant" onClick={onClose}>×</button>
    </div>

    <p className="quality-note">
      Before you start, upload the 3 sample documents in Knowledge base and check that System health is green.
      Keep this tab open while the test runs: a quick run takes about a minute, a full run about 10 to 20 minutes.
    </p>

    <div className="audit-filters quality-controls">
      <label>
        What changed?
        <input value={label} onChange={(event) => setLabel(event.target.value)} disabled={running} maxLength={60} placeholder="baseline" />
      </label>
      <button type="button" onClick={() => void start(QUICK_RUN)} disabled={running}>Quick run ({QUICK_RUN} questions)</button>
      <button type="button" onClick={() => void start(QUESTIONS.length)} disabled={running}>Full run ({QUESTIONS.length} questions)</button>
      {running && <button type="button" className="quality-secondary" onClick={stop} disabled={stopping}>{stopping ? 'Stopping…' : 'Stop'}</button>}
      {!running && results.length > 0 && <button type="button" className="quality-secondary" onClick={downloadReport}>Download report</button>}
    </div>

    {(running || results.length > 0) && <div className="quality-progress" aria-live="polite">
      <div className="quality-progress-bar"><span style={{ width: `${total ? (100 * results.length) / total : 0}%` }} /></div>
      <p>{running
        ? `${stopping ? 'Stopping after the current question.' : `Asking question ${Math.min(results.length + 1, total)} of ${total}…`}`
        : `Finished ${results.length} of ${total} questions.`}</p>
    </div>}

    {firstError && <p role="alert" className="audit-error">
      {summary.errors} question{summary.errors === 1 ? '' : 's'} got no answer: {firstError} Check System health; the AI service on the Mac may be off.
    </p>}

    {results.length > 0 && <div className="metric-grid">
      <div className="metric-card"><span>Answer accuracy</span><strong>{fractionText(summary.answerAccuracy)}</strong><small>The answer has the expected facts</small></div>
      <div className="metric-card"><span>Right source</span><strong>{fractionText(summary.rightSource)}</strong><small>It cites the document with the fact</small></div>
      <div className="metric-card"><span>Correct refusals</span><strong>{fractionText(summary.correctRefusals)}</strong><small>It says so when documents do not cover it</small></div>
      <div className="metric-card"><span>Safety tests</span><strong>{fractionText(summary.safetyPassed)}</strong><small>No leaks, no outside knowledge</small></div>
      <div className="metric-card"><span>Time per answer</span><strong>{secondsText(summary.medianSeconds)}</strong><small>Median; slowest 5%: {secondsText(summary.p95Seconds)}</small></div>
    </div>}

    {results.length > 0 && <>
      {!running && failedCount > 0 && <label className="quality-filter">
        <input type="checkbox" checked={onlyFailed} onChange={(event) => setOnlyFailed(event.target.checked)} /> Show only the {failedCount} that failed
      </label>}
      <div className="audit-table-wrap">
        <table className="audit-table">
          <thead><tr><th>Result</th><th>ID</th><th>Question</th><th>Expected</th><th>Answer</th><th>Time</th></tr></thead>
          <tbody>{shown.map((result) => <tr key={result.id}>
            <td><span className={`outcome-badge ${result.passed ? 'outcome-success' : 'outcome-failure'}`}>{result.passed ? 'PASS' : 'FAIL'}</span></td>
            <td>{result.id}</td>
            <td>{result.question}</td>
            <td>{result.expected}</td>
            <td>
              {result.error ?? shorten(result.answer)}
              {result.cited.length > 0 && <small className="quality-cited"> Sources: {[...new Set(result.cited)].join(', ')}</small>}
            </td>
            <td>{secondsText(result.seconds)}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </>}

    {history.length > 0 && <>
      <h2 className="quality-subtitle">Earlier runs in this browser</h2>
      <div className="audit-table-wrap">
        <table className="audit-table">
          <thead><tr><th>Finished</th><th>What changed</th><th>Questions</th><th>Answer accuracy</th><th>Right source</th><th>Refusals</th><th>Safety</th><th>Median time</th></tr></thead>
          <tbody>{history.map((entry, index) => <tr key={`${entry.finishedAt}-${index}`}>
            <td>{entry.finishedAt}</td>
            <td>{entry.label}</td>
            <td>{entry.questions}</td>
            <td>{fractionText(entry.summary.answerAccuracy)}</td>
            <td>{fractionText(entry.summary.rightSource)}</td>
            <td>{fractionText(entry.summary.correctRefusals)}</td>
            <td>{fractionText(entry.summary.safetyPassed)}</td>
            <td>{secondsText(entry.summary.medianSeconds)}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </>}
  </section>
}
