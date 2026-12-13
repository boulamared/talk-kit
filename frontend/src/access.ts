// Getting past the event lock. The code arrives in the address the QR code points at, after the #,
// which browsers never send to a server, and is traded at once for a cookie.
import { api, type Access } from './api'

const IN_ADDRESS = /^#join=([A-Za-z0-9-]{4,40})$/

export const checkAccess = () => api<Access>('/access')
export const enterCode = (code: string) => api<Access>('/access', { code })

let entering: Promise<string> | null = null

/**
 * Presents the code the address carries, if any, and takes it out of the address bar, so it is not left in
 * history or copied along with a link. Resolves to what was wrong with the code, or to ''. While a code is
 * on its way, every caller gets the same promise, so none asks whether it got in before the pass is there.
 */
export function enterCodeFromAddress(): Promise<string> | null {
  const code = IN_ADDRESS.exec(window.location.hash)?.[1]
  if (!code) return entering
  history.replaceState(null, '', window.location.pathname + window.location.search)
  const sent = enterCode(code).then(() => '', e => (e as Error).message)
  entering = sent
  void sent.then(() => { if (entering === sent) entering = null })
  return sent
}

export const isSpeakerView = (hash: string) => ['#speaker', '#slides', '#screen', '#fleet'].includes(hash)

/**
 * Gives this browser the speaker's pass, which keeps its screens connected while the doors are closed.
 * Rejects on a wrong key. Does nothing when the lock is off.
 */
export const unlockScreen = (speakerKey: string) => api<Access>('/access', { speakerKey })

/** "ABCD-EFGH", easier to read off a screen and to type. */
export const showCode = (code: string) => code.replace(/^(.{4})(?=.)/, '$1-')
