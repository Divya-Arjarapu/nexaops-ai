import { resolveApiBaseUrl } from './aiHealth.ts'
import { getApiAccessToken } from '../auth/apiToken.ts'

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
      const result = await this.uploader(file)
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
  const body: unknown = await response.json().catch(() => null)
  if (!response.ok) {
    const message = typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string'
      ? body.message
      : `Upload failed (HTTP ${response.status}).`
    throw new Error(message)
  }
  if (!isDocumentUploadResult(body)) throw new Error('The backend returned an unexpected upload response.')
  if (body.status !== 'READY' || body.embeddingCount !== body.chunkCount) {
    throw new Error(body.message || 'The document is not ready for search yet.')
  }
  return body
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

export function validateDocumentFile(file: File): string | null {
  const extension = file.name.split('.').pop()?.toLowerCase()
  if (!['pdf', 'txt', 'text'].includes(extension ?? '')) return 'Choose a PDF or plain-text file.'
  if (file.size === 0) return 'The selected file is empty.'
  if (file.size > 10 * 1024 * 1024) return 'Files must be 10 MiB or smaller.'
  return null
}
