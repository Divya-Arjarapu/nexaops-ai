import { useRef, useState } from 'react'
import { AdminApiError, uploadAdminDocument } from '../api/admin.ts'
import { validateDocumentFile, type DocumentUploadResult } from '../api/documents.ts'

export function DocumentUpload({ token, onUploaded, onSessionExpired }: {
  token: string | null
  onUploaded?: (result: DocumentUploadResult) => void
  onSessionExpired?: () => void
}) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [file, setFile] = useState<File | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [feedbackState, setFeedbackState] = useState<'idle' | 'processing' | 'success' | 'failure'>('idle')
  const [result, setResult] = useState<DocumentUploadResult | null>(null)
  const inFlight = useRef(false)

  async function submit() {
    if (!file || inFlight.current) return
    const validationError = validateDocumentFile(file)
    if (validationError) { setMessage(validationError); setFeedbackState('failure'); return }
    inFlight.current = true
    setBusy(true)
    setFeedbackState('processing')
    setMessage('Uploading, extracting, and generating embeddings…')
    setResult(null)
    try {
      const uploaded = await uploadAdminDocument(file, token)
      setResult(uploaded)
      setFeedbackState('success')
      setMessage(uploaded.message)
      setFile(null)
      if (inputRef.current) inputRef.current.value = ''
      onUploaded?.(uploaded)
    } catch (error) {
      if (error instanceof AdminApiError && error.status === 401) {
        setFeedbackState('failure')
        setMessage('Your admin session expired. Sign in again to upload documents.')
        onSessionExpired?.()
      } else {
        setFeedbackState('failure')
        setMessage(error instanceof Error ? error.message : 'The upload could not be completed.')
      }
    } finally {
      inFlight.current = false
      setBusy(false)
    }
  }

  return <section className="document-upload" aria-label="Upload a document">
    <label className="document-upload-picker">
      <span>Knowledge documents</span>
      <input ref={inputRef} type="file" accept=".pdf,.txt,.text,application/pdf,text/plain" disabled={busy}
        onChange={(event) => { const next = event.target.files?.[0] ?? null; setFile(next); setResult(null); setFeedbackState('idle'); setMessage(next ? validateDocumentFile(next) ?? '' : '') }} />
    </label>
    {file && <div className="document-upload-selected"><span>{file.name} · {(file.size / 1024).toFixed(1)} KB</span>
      <button type="button" onClick={() => setFile(null)} disabled={busy}>Remove</button></div>}
    <button className="document-upload-button" type="button" onClick={() => void submit()} disabled={!file || busy || Boolean(validateDocumentFile(file))}>
      {busy ? 'Processing document…' : 'Upload and process'}
    </button>
    {message && <p className={`document-upload-message ${feedbackState === 'success' ? 'is-success' : ''}`} role={feedbackState === 'failure' ? 'alert' : 'status'} aria-live={feedbackState === 'failure' ? 'assertive' : 'polite'}>{message}</p>}
    {result && <dl className="document-upload-result">
      <div><dt>Document ID</dt><dd>{result.documentId}</dd></div>
      <div><dt>Status</dt><dd>{result.status}</dd></div>
      <div><dt>Indexed</dt><dd>{result.embeddingCount}/{result.chunkCount} chunks embedded · {result.characterCount.toLocaleString()} characters{result.pageCount === null ? '' : ` · ${result.pageCount} pages`}</dd></div>
    </dl>}
  </section>
}
