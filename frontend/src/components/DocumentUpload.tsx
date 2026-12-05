import { useRef, useState } from 'react'
import { AdminApiError, uploadAdminDocument } from '../api/admin.ts'
import { validateDocumentFile, waitForDocumentReady, type DocumentUploadResult } from '../api/documents.ts'

type UploadItem = { filename: string; status: 'uploading' | 'processing' | 'ready' | 'failed'; message: string }

export function DocumentUpload({ token, onUploaded, onSessionExpired }: {
  token: string | null
  onUploaded?: (result: DocumentUploadResult) => void
  onSessionExpired?: () => void
}) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [files, setFiles] = useState<File[]>([])
  const [items, setItems] = useState<UploadItem[]>([])
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [feedbackState, setFeedbackState] = useState<'idle' | 'processing' | 'success' | 'failure'>('idle')
  const [result, setResult] = useState<DocumentUploadResult | null>(null)
  const inFlight = useRef(false)

  async function submit() {
    if (!files.length || inFlight.current) return
    if (files.length > 5) { setMessage('Upload at most five files at a time.'); setFeedbackState('failure'); return }
    if (files.reduce((total, file) => total + file.size, 0) > 50 * 1024 * 1024) {
      setMessage('Selected files must total 50 MiB or less.'); setFeedbackState('failure'); return
    }
    const errors = files.map(validateDocumentFile)
    const invalid = errors.findIndex(Boolean)
    if (invalid >= 0) { setMessage(`${files[invalid].name}: ${errors[invalid]}`); setFeedbackState('failure'); return }
    inFlight.current = true
    setBusy(true)
    setFeedbackState('processing')
    setMessage(`Uploading and processing ${files.length} document${files.length === 1 ? '' : 's'}…`)
    setResult(null)
    setItems(files.map((file) => ({ filename: file.name, status: 'uploading', message: 'Uploading original file…' })))
    const outcomes = await Promise.allSettled(files.map(async (file, index) => {
      try {
        const accepted = await uploadAdminDocument(file, token)
        setItems((current) => current.map((item, row) => row === index
          ? { ...item, status: 'processing', message: accepted.message } : item))
        const completed = await waitForDocumentReady(accepted, fetch, token ?? undefined, (progress) => {
          setItems((current) => current.map((item, row) => row === index
            ? { ...item, status: 'processing', message: `${progress.status}: ${progress.message}` } : item))
        })
        setItems((current) => current.map((item, row) => row === index
          ? { ...item, status: 'ready', message: completed.message } : item))
        setResult(completed)
        return completed
      } catch (error) {
        const message = error instanceof Error ? error.message : 'The upload could not be completed.'
        setItems((current) => current.map((item, row) => row === index
          ? { ...item, status: 'failed', message } : item))
        throw error
      }
    }))
    const completed = outcomes.flatMap((outcome) => outcome.status === 'fulfilled' ? [outcome.value] : [])
    if (completed.length > 0) onUploaded?.(completed[completed.length - 1])
    setFeedbackState(completed.length === files.length ? 'success' : 'failure')
    setMessage(`${completed.length} of ${files.length} documents finished successfully.`)
    setFiles([])
    if (inputRef.current) inputRef.current.value = ''
    if (outcomes.some((outcome) => outcome.status === 'rejected' && outcome.reason instanceof AdminApiError && outcome.reason.status === 401)) {
      onSessionExpired?.()
    }
    {
      inFlight.current = false
      setBusy(false)
    }
  }

  return <section className="document-upload" aria-label="Upload a document">
    <label className="document-upload-picker">
      <span>Knowledge documents</span>
      <input ref={inputRef} type="file" multiple accept=".pdf,.txt,.text,application/pdf,text/plain" disabled={busy}
        onChange={(event) => { const next = Array.from(event.target.files ?? []); setFiles(next); setItems([]); setResult(null); setFeedbackState('idle'); setMessage(next.length ? `${next.length} file${next.length === 1 ? '' : 's'} selected.` : '') }} />
    </label>
    {files.length > 0 && <div className="document-upload-selected"><span>{files.length} selected · {(files.reduce((total, file) => total + file.size, 0) / 1024).toFixed(1)} KB</span>
      <button type="button" onClick={() => setFiles([])} disabled={busy}>Clear</button></div>}
    <button className="document-upload-button" type="button" onClick={() => void submit()} disabled={!files.length || busy}>
      {busy ? 'Processing documents…' : `Upload ${files.length || ''} and process`}
    </button>
    {items.length > 0 && <ul className="document-upload-queue" aria-label="Upload progress">{items.map((item, index) =>
      <li key={`${item.filename}-${index}`} className={`upload-state-${item.status}`}><strong>{item.filename}</strong><span>{item.status.toUpperCase()}</span><p>{item.message}</p></li>)}</ul>}
    {message && <p className={`document-upload-message ${feedbackState === 'success' ? 'is-success' : ''}`} role={feedbackState === 'failure' ? 'alert' : 'status'} aria-live={feedbackState === 'failure' ? 'assertive' : 'polite'}>{message}</p>}
    {result && <dl className="document-upload-result">
      <div><dt>Document ID</dt><dd>{result.documentId}</dd></div>
      <div><dt>Status</dt><dd>{result.status}</dd></div>
      <div><dt>Indexed</dt><dd>{result.embeddingCount}/{result.chunkCount} chunks embedded{result.characterCount > 0 ? ` · ${result.characterCount.toLocaleString()} characters` : ''}{result.pageCount === null ? '' : ` · ${result.pageCount} pages`}</dd></div>
    </dl>}
  </section>
}
