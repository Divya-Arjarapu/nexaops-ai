import type { DemoSession } from '../api/auth.ts'

const KEY = 'nexaops.demoSession'

/** Demo sessions live in sessionStorage (cleared when the tab closes) and are dropped once expired. */
export function loadDemoSession(storage: Storage | undefined = globalThis.sessionStorage, now = Date.now()): DemoSession | null {
  try {
    const raw = storage?.getItem(KEY)
    if (!raw) return null
    const session = JSON.parse(raw) as DemoSession
    if (typeof session?.token !== 'string' || Date.parse(session.expiresAt) <= now) {
      storage?.removeItem(KEY)
      return null
    }
    return session
  } catch {
    return null
  }
}

export function saveDemoSession(session: DemoSession, storage: Storage | undefined = globalThis.sessionStorage): void {
  try { storage?.setItem(KEY, JSON.stringify(session)) } catch { /* storage unavailable: session lasts for this page only */ }
}

export function clearDemoSession(storage: Storage | undefined = globalThis.sessionStorage): void {
  try { storage?.removeItem(KEY) } catch { /* ignore */ }
}
