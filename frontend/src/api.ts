import { currentLang } from './i18n'
export type Poll = { id: string; k: string; q: string; o: string[] }
export type Results = {
  pollId: string; kicker: string; question: string; total: number; summary: string
  results: { option: string; votes: number; percent: number }[]
}
/** A screen designed once on the server and shown to everyone. */
export type Designed = {
  pollId: string; status: 'generating' | 'ready'; source: 'ai' | 'standard' | null; ui: unknown; millis: number | null
}
export type RecapData = { votes: Results[]; screen: Designed | null }
export type TalkNow = {
  status: 'waiting' | 'live'
  slide: null | {
    number: number; total: number; chapter: string; title: string; points: string[]; takeaway: string | null
    vote: null | { state: 'coming' | 'open' | 'closed'; results: { option: string; percent: number }[] | null }
  }
}
/** The event lock as an admitted screen sees it. code is null when the lock is off. */
export type DoorState = { locked: boolean; open: boolean; code: string | null }
/** waiting: the code was right and only the closed doors keep this device out. */
export type Access = { locked: boolean; open: boolean; admitted: boolean; waiting: boolean }

export type Snapshot = {
  door?: DoorState
  now?: TalkNow
  /** The phone's live bar, as an A2UI surface. */
  bar?: { id: string; kind: string; create: A2uiMessage; update: A2uiMessage[] }
  /** The speaker has put the big join code over the slide. */
  join?: boolean
  deck?: { slide: number; step: number; view: 'slide' | 'vote' | 'recap'; by: string; rev: number }
  /** Several phones asked the companion about the same thing during this slide: counts only, never what they typed. */
  hint?: { slide: number; topic: string; people: number; line: string } | null
  /** The companion's bet on the open vote: sealed while the room votes, revealed with the results. */
  lion?: { pollId: string; round: number; status: 'thinking' | 'sealed' | 'revealed'; pick?: number | null; option?: string | null
    reason?: string | null; right?: boolean | null; source?: string | null } | null
  /** The guardrail slide's live counter: stopped by the guard, and rule-breaking messages it let through. */
  guard?: { stopped: number; passed: number }
  /** The command center: the agent's run as it happens, every step an event the big screen draws. */
  command?: CommandRun | null
  recap?: RecapData | null
  voteScreen?: Designed | null
  resultScreen?: Designed | null
  version: number
  state: { pollId: string | null; open: boolean; round: number; opened?: boolean }
  results: Results | null
  events: { svc: string; tool: string; ok: boolean; at: number }[]
  questionCount: number
  /** the questions the speaker chose to show, words only */
  picked: string[]
  /** the open question: its words, whether answers are being taken, and how many came in */
  opinion: { id: string; k: string; q: string; open: boolean; count: number }
  /** The AI is sorting the room's answers to the open question. */
  sorting?: boolean
  /** The AI is reading how the room used the companion. */
  reading?: boolean
  cards?: { id: string; kind: string; create: A2uiMessage; update: A2uiMessage[] }[]
  /** What the big screen draws with A2UI right now. */
  stage?: { id: string; kind: string; create: A2uiMessage; update: A2uiMessage[] }[]
  /** Changes when the speaker's private draft does; says nothing about its content. */
  draft?: string | null
}
/** An A2UI v1.0 message from the agent to the renderer. */
export type A2uiMessage = {
  version: string
  createSurface?: { surfaceId: string; catalogId: string }
  updateComponents?: unknown; updateDataModel?: unknown; deleteSurface?: unknown
}
export type Invoice = {
  id: string; month: string; total: number; paid: boolean; reason: string; extraCharge: boolean
  previousTotal: number | null; wallet: number; lines: { item: string; amount: number }[]
}
export type Step = {
  kind: 'guard' | 'model' | 'tool' | 'app'; name: string; service: string; input: string | null; output: string | null; ok: boolean; ms: number
}
export type Wire = { dir: 'sent' | 'received'; label: string; body: string }
/** mood: how the companion ends the turn, decided by the server from what the agent loop did. */
export type Done = { text: string; messages: A2uiMessage[]; how: A2uiMessage; mood?: string }

export async function api<T>(path: string, body?: unknown, headers: Record<string, string> = {}): Promise<T> {
  const response = await fetch('/api' + path, body === undefined ? { headers } : {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-AEM': '1', ...headers },
    body: JSON.stringify(body),
  })
  const data = await response.json().catch(() => null)
  if (!response.ok) throw new Error(data?.error ?? 'That did not go through. Try again.')
  return data as T
}

/** POSTs a chat message and reads the server-sent events of the answer. */
export async function chat(
  message: string,
  on: { text: (delta: string) => void; reset: () => void; tool?: (name: string) => void; mood?: (mood: string) => void },
): Promise<Done> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream', 'X-AEM': '1' },
    // the agent answers in the language picked on this phone
    body: JSON.stringify({ message, lang: currentLang() }),
  })
  if (!response.ok || !response.body) {
    const data = await response.json().catch(() => null)
    throw new Error(data?.error ?? 'The agent is not available. Use the buttons below.')
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += value
    let end
    while ((end = buffer.indexOf('\n\n')) >= 0) {
      const lines = buffer.slice(0, end).split('\n')
      buffer = buffer.slice(end + 2)
      const name = lines.find(l => l.startsWith('event:'))?.slice(6).trim()
      const raw = lines.filter(l => l.startsWith('data:')).map(l => l.slice(5)).join('\n')
      if (!name || !raw) continue
      const data = JSON.parse(raw)
      if (name === 'text') on.text(data.delta)
      else if (name === 'reset') on.reset()
      else if (name === 'tool') on.tool?.(data.name)
      else if (name === 'mood') on.mood?.(data.mood)
      else if (name === 'done') return data as Done
      else if (name === 'failed') throw new Error(data.error)
    }
  }
  throw new Error('The connection was lost. Try again.')
}

/** Attaches a CV. It only waits on the server until the person confirms; nothing is sent anywhere else. */
export async function attachCv(file: File): Promise<{ name: string; size: number }> {
  const form = new FormData()
  form.append('file', file)
  const response = await fetch('/api/cv', { method: 'POST', headers: { 'X-AEM': '1' }, body: form })
  const data = await response.json().catch(() => null)
  if (!response.ok) throw new Error(data?.error ?? 'The file did not go through. Try again.')
  return data
}

/** The file waiting for this person, if any. */
export const currentCv = () => api<{ name?: string; size?: number; review?: boolean }>('/cv')

export const removeCv = () => fetch('/api/cv', { method: 'DELETE', headers: { 'X-AEM': '1' } }).then(() => undefined)

export type CommandEvent = {
  n: number; at: number; phase: 'start' | 'end' | 'mood'; kind: string; node: string; via?: string | null
  label: string; input?: string | null; detail?: string | null; ok?: boolean | null; ms?: number | null
}
export type CommandRun = {
  id: string; prompt: string; status: 'running' | 'waiting' | 'done' | 'failed'; simulated: boolean; startedAt: number
  events: CommandEvent[]; reply: string; mood?: string | null; error?: string | null
  cards: { id: string; create: A2uiMessage; update?: A2uiMessage[] }[]
}

/** The agents in the room, for the fleet screen: no message and no session id, only names and what each is doing. */
export type FleetAgent = { name: string; status: 'queued' | 'guard' | 'thinking' | 'tool' | 'drawing' | 'waiting' | 'stopped' | 'failed' | 'idle'; doing: string; turns: number; since: number }
export type FleetView = {
  now: number; modelOn: boolean; agents: FleetAgent[]; services: { label: string; count: number }[]
  totals: { connections: number; awake: number; working: number; waiting: number; stopped: number; failed: number; idle: number; capacity: number; busy: number; queued: number; turns: number; toolCalls: number; blocked: number }
}

/** The agent of this phone, for this phone only: its status and the steps of its own turns. */
export type MyAgentStep = { at: number; kind: string; label: string; service?: string | null; ms?: number | null; ok?: boolean | null; note?: string | null }
export type MyAgent = {
  now: number; modelOn: boolean; name: string | null; status: string; doing: string; since: number; turns: number
  toolCalls: number; blocked: number; steps: MyAgentStep[]; tools: { label: string; count: number }[]
}
