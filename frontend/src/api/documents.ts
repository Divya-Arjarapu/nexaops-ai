import { resolveApiBaseUrl } from './aiHealth.ts'
import { getApiAccessToken, reportApiUnauthorized } from '../auth/apiToken.ts'

export type DocumentProcessingStatus = 'UPLOADED' | 'PROCESSING' | 'READY' | 'FAILED'

export type DocumentUploadResult = {
  documentId: string
  filename: string
  status: DocumentProcessingStatus
  characterCount: number
  pageCount: number | null
  chunkCount: number
  embeddingCount: number
  message: string
}

export type DocumentUploadState = { status: 'loading' | 'success' | 'error'; message: string; result?: DocumentUploadResult }
export type DocumentProcessingProgress = {
  documentId: string
  filename: string
  status: DocumentProcessingStatus
  message: string
  chunkCount: number
  embeddingCount: number
  attemptCount: number
  lastError: string | null
}
type DocumentUploader = (file: File) => Promise<DocumentUploadResult>

export class DocumentUploadCoordinator {
  private inFlight = false
  private readonly uploader: DocumentUploader

  constructor(uploader: DocumentUploader = uploadDocument) {
    this.uploader = uploader
  }

  async submit(file: File, onState: (state: DocumentUploadState) => void): Promise<void> {
    if (this.inFlight) return
    const validationError = validateDocumentFile(file)
    if (validationError) {
      onState({ status: 'error', message: validationError })
      return
    }
    this.inFlight = true
    onState({ status: 'loading', message: 'Uploading and processing document…' })
    try {
      const accepted = await this.uploader(file)
      const result = await waitForDocumentReady(accepted, fetch, undefined, (progress) => {
        onState({ status: 'loading', message: `${progress.status}: ${progress.message}` })
      })
      onState({ status: 'success', message: 'Document uploaded and text extracted.', result })
    } catch (error) {
      onState({ status: 'error', message: error instanceof Error ? error.message : 'The upload could not be completed.' })
    } finally {
      this.inFlight = false
    }
  }
}

export async function uploadDocument(file: File, fetcher: typeof fetch = fetch, token?: string): Promise<DocumentUploadResult> {
  const accessToken = token ?? await getApiAccessToken()
  const form = new FormData()
  form.append('file', file)
  const headers = accessToken ? { Authorization: `Bearer ${accessToken}` } : undefined
  const response = await fetcher(`${resolveApiBaseUrl()}/documents`, { method: 'POST', body: form, headers })
  reportApiUnauthorized(response.status)
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) {
    const message = typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string'
      ? body.message
      : `Upload failed (HTTP ${response.status}).`
    throw new Error(message)
  }
  if (!isDocumentUploadResult(body)) throw new Error('The backend returned an unexpected upload response.')
  if (body.status === 'READY' && body.embeddingCount !== body.chunkCount) {
    throw new Error('The backend reported READY before every chunk was embedded.')
  }
  return body
}

export async function getDocumentProcessingStatus(
  documentId: string,
  fetcher: typeof fetch = fetch,
  token?: string,
): Promise<DocumentProcessingProgress> {
  const accessToken = token ?? await getApiAccessToken()
  const response = await fetcher(`${resolveApiBaseUrl()}/documents/${encodeURIComponent(documentId)}`, {
    headers: accessToken ? { Authorization: `Bearer ${accessToken}`, Accept: 'application/json' } : { Accept: 'application/json' },
    cache: 'no-store',
  })
  reportApiUnauthorized(response.status)
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) {
    const message = typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string'
      ? body.message : `Processing status failed (HTTP ${response.status}).`
    throw new Error(message)
  }
  if (!isProcessingProgress(body)) throw new Error('The backend returned an unexpected processing status.')
  const row = body as Record<string, unknown>
  return { ...row, embeddingCount: row.embeddedChunkCount as number } as DocumentProcessingProgress
}

export async function waitForDocumentReady(
  accepted: DocumentUploadResult,
  fetcher: typeof fetch = fetch,
  token?: string,
  onProgress?: (progress: DocumentProcessingProgress) => void,
  pollIntervalMs = 1000,
  maxPolls = 900,
): Promise<DocumentUploadResult> {
  if (accepted.status === 'READY' && accepted.embeddingCount === accepted.chunkCount) return accepted
  if (accepted.status === 'FAILED') throw new Error(accepted.message || 'Document processing failed.')
  for (let attempt = 0; attempt < maxPolls; attempt++) {
    await new Promise((resolve) => setTimeout(resolve, pollIntervalMs))
    const progress = await getDocumentProcessingStatus(accepted.documentId, fetcher, token)
    onProgress?.(progress)
    if (progress.status === 'FAILED') {
      throw new Error(progress.lastError || progress.message || 'Document processing failed.')
    }
    if (progress.status === 'READY') {
      if (progress.chunkCount < 1 || progress.embeddingCount !== progress.chunkCount) {
        throw new Error('The backend reported READY before every chunk was embedded.')
      }
      return {
        ...accepted, status: 'READY', chunkCount: progress.chunkCount,
        embeddingCount: progress.embeddingCount, message: progress.message,
      }
    }
  }
  throw new Error('Document processing is taking longer than expected. Check its status in the document list.')
}

function isDocumentUploadResult(value: unknown): value is DocumentUploadResult {
  if (typeof value !== 'object' || value === null) return false
  const result = value as Record<string, unknown>
  const validStatuses: DocumentProcessingStatus[] = ['UPLOADED', 'PROCESSING', 'READY', 'FAILED']
  return typeof result.documentId === 'string' && typeof result.filename === 'string' &&
    typeof result.status === 'string' && validStatuses.includes(result.status as DocumentProcessingStatus) &&
    typeof result.characterCount === 'number' &&
    (typeof result.pageCount === 'number' || result.pageCount === null) &&
    typeof result.chunkCount === 'number' && typeof result.embeddingCount === 'number' &&
    typeof result.message === 'string'
}

function isProcessingProgress(value: unknown): value is DocumentProcessingProgress {
  if (typeof value !== 'object' || value === null) return false
  const row = value as Record<string, unknown>
  const statuses: DocumentProcessingStatus[] = ['UPLOADED', 'PROCESSING', 'READY', 'FAILED']
  return typeof row.documentId === 'string' && typeof row.filename === 'string' &&
    typeof row.status === 'string' && statuses.includes(row.status as DocumentProcessingStatus) &&
    typeof row.message === 'string' && typeof row.chunkCount === 'number' &&
    typeof row.embeddedChunkCount === 'number' && typeof row.attemptCount === 'number' &&
    (typeof row.lastError === 'string' || row.lastError === null)
}

export function validateDocumentFile(file: File): string | null {
  const extension = file.name.split('.').pop()?.toLowerCase()
  if (!['pdf', 'txt', 'text'].includes(extension ?? '')) return 'Choose a PDF or plain-text file.'
  if (file.size === 0) return 'The selected file is empty.'
  if (file.size > 10 * 1024 * 1024) return 'Files must be 10 MiB or smaller.'
  return null
}
