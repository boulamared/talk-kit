// Forms as a conversation: a workshop reservation, a meeting request with the Acme team, or an application to
// Acme with the attached CV. When the agent (or a button) starts one, the chat asks for the details one question at a time,
// then shows what will be sent and waits for a yes. The answers go from the phone straight to the server and the
// event's Google Sheet: they never reach the AI model.
import { useEffect, useRef } from 'react'
import { CalendarCheck, FileUser, Mail, Pencil, X } from 'lucide-react'

export type Workshop = { sessionId: string; title: string; time: string; room: string; seatsLeft: number }
export type Kind = 'reserve' | 'meeting' | 'cv'
export type Field = 'name' | 'email' | 'company' | 'message' | 'phone' | 'linkedin'
export type Step = Field | 'confirm' | 'sending'
/** What started a form: the workshop, the meeting's topic, or the attached CV (with the person's words, if given). */
export type Start =
  | ({ kind: 'reserve' } & Workshop)
  | { kind: 'meeting'; topic: string }
  | { kind: 'cv'; fileName: string; message?: string; path?: string }
/** A form in progress; flow is the questions it asks, fixed when it starts. */
export type Booking = Start & { step: Step; flow: Field[] } & Record<Field, string>
export type Booked = { id: string; sessionId: string; title: string; date: string; start: string; room: string }

export const short = (title: string) => title.split(' :')[0]

/** The questions a form asks, in order: an application asks for a few words only if the person has not written them yet. */
export const flowOf = (s: Start): Field[] => s.kind === 'reserve' ? ['name', 'email', 'company']
  : s.kind === 'meeting' ? ['name', 'email', 'company', 'message']
    : ['name', 'email', 'phone', 'linkedin', ...(s.message?.trim() ? [] : ['message' as const])]

const TOPICS: Record<string, string> = { business: 'a project together', jobs: 'a job at Acme', partnership: 'a partnership', other: 'your question' }

/** The form's name, as the chat and the confirmation say it. */
export const subject = (b: Start) => b.kind === 'reserve' ? short(b.title)
  : b.kind === 'meeting' ? 'a meeting with the Acme team' : 'your application to Acme'

export const intro = (b: Start) => b.kind === 'reserve'
  ? `Let's reserve your place at ${short(b.title)}. Three quick questions: your answers go straight to the Acme team, not to the AI.`
  : b.kind === 'meeting'
    ? `Let's ask the Acme team for a meeting about ${TOPICS[b.topic] ?? TOPICS.other}. Four quick questions: your answers go straight to the team, not to the AI.`
    : `Let's apply to Acme with ${b.fileName}. A few quick questions: your answers go straight to Acme, not to the AI.`

const EVENT = 'aem:form'

function useStart(start: Start) {
  const started = useRef(false)
  useEffect(() => {
    if (started.current) return
    started.current = true
    window.dispatchEvent(new CustomEvent(EVENT, { detail: start }))
  }, [start])
}

/** The card the agent's reservation offer becomes: the workshop, and the start of the questions in the chat. */
export function ReserveStart(workshop: Workshop) {
  useStart({ kind: 'reserve', ...workshop })
  return (
    <div className="card booking">
      <span className="badge" aria-hidden="true"><CalendarCheck size={20} strokeWidth={1.8} /></span>
      <div>
        <p className="k">Workshop reservation</p>
        <h2 dir="auto">{short(workshop.title)}</h2>
        <p className="note">{workshop.time} · {workshop.room} · {workshop.seatsLeft === 1 ? '1 place left' : workshop.seatsLeft + ' places left'}</p>
      </div>
    </div>
  )
}

export function MeetingStart({ topic }: { topic: string }) {
  useStart({ kind: 'meeting', topic })
  return (
    <div className="card booking">
      <span className="badge" aria-hidden="true"><Mail size={20} strokeWidth={1.8} /></span>
      <div>
        <p className="k">Meeting request</p>
        <h2 dir="auto">Meet the Acme team</h2>
        <p className="note">About {TOPICS[topic] ?? TOPICS.other}. They answer by e-mail.</p>
      </div>
    </div>
  )
}

export function CvStart({ fileName, message, path }: { fileName: string; message?: string; path?: string }) {
  useStart({ kind: 'cv', fileName, message, path })
  return (
    <div className="card booking">
      <span className="badge" aria-hidden="true"><FileUser size={20} strokeWidth={1.8} /></span>
      <div>
        <p className="k">Application to Acme</p>
        <h2 dir="auto">{fileName}</h2>
        <p className="note">Nothing is sent until you say yes.</p>
      </div>
    </div>
  )
}

/** Calls back when a form is started in the chat. */
export function onReserve(start: (s: Start) => void) {
  const listener = (e: Event) => start((e as CustomEvent).detail)
  window.addEventListener(EVENT, listener)
  return () => window.removeEventListener(EVENT, listener)
}

export const QUESTIONS: Record<Field, { ask: string; placeholder: string; optional?: boolean }> = {
  name: { ask: 'What is your full name?', placeholder: 'Your full name' },
  email: { ask: 'Thanks. Which e-mail should the Acme team use?', placeholder: 'Your e-mail' },
  company: { ask: 'And your company?', placeholder: 'Your company' },
  message: { ask: 'Last one: in a sentence or two, what would you like to talk about?', placeholder: 'What you would like to talk about' },
  phone: { ask: 'A phone number they can call? Type “skip” if you prefer e-mail only.', placeholder: 'Your phone, or skip', optional: true },
  linkedin: { ask: 'Your LinkedIn address? Type “skip” to leave it out.', placeholder: 'linkedin.com/in/…, or skip', optional: true },
}

/** The question for this step of this form: an application asks for different words than a meeting. */
export const question = (b: Booking, step: Field) => b.kind === 'cv' && step === 'message'
  ? { ask: 'Last one: in a sentence or two, tell the team about yourself and what you are looking for.', placeholder: 'A few words about you' }
  : QUESTIONS[step]

const SKIP = /^(skip|no|non|none|-|passer|لا)$/i

/** The answer as it will be kept: an optional question answered with "skip" is left empty. */
export const kept = (step: Field, value: string) => QUESTIONS[step].optional && SKIP.test(value.trim()) ? '' : value.trim()

/** Checks one answer in the phone; the server checks everything again. An empty string means it is fine. */
export function check(step: Field, value: string, kind: Kind = 'meeting') {
  const v = kept(step, value)
  if (step === 'name') return v.length < 2 || v.length > 80 ? 'Give your full name, please.' : ''
  if (step === 'email') return /^[^\s@<>"]{1,64}@[^\s@<>"]{1,190}\.[^\s@<>"]{2,}$/.test(v) && v.length <= 120 ? '' : 'That e-mail does not look right. Try again?'
  if (step === 'company') return v.length < 1 || v.length > 80 ? 'Give your company, please.' : ''
  if (step === 'message') return v.length < 2 ? (kind === 'cv' ? 'Write a few words about yourself.' : 'Say in a few words what you would like to talk about.')
    : v.length > (kind === 'cv' ? 500 : 1000) ? `Keep it under ${kind === 'cv' ? 500 : 1000} characters.` : ''
  if (step === 'phone') return v.length <= 30 && /^[+0-9 ().-]*$/.test(v) ? '' : 'That phone number does not look right. Try again, or type skip.'
  return !v || (v.length <= 200 && /^(https:\/\/)?([a-z]{2,3}\.)?linkedin\.com\/\S+$/i.test(v)) ? '' : 'That does not look like a LinkedIn address. Try again, or type skip.'
}

const LABELS: Record<Field, string> = { name: 'Name', email: 'E-mail', company: 'Company', message: 'Message', phone: 'Phone', linkedin: 'LinkedIn' }

/** What will be sent, and the yes that sends it. */
export function Confirm({ booking, onYes, onEdit, onCancel }: {
  booking: Booking; onYes: () => void; onEdit: () => void; onCancel: () => void
}) {
  const sending = booking.step === 'sending'
  const k = booking.kind
  return (
    <div className="card decision confirmres" role="group" aria-label="Check what will be sent">
      <p className="k">{k === 'reserve' ? 'Ready to reserve' : 'Ready to send'}</p>
      <h2 dir="auto">{k === 'reserve' ? short(booking.title) : k === 'meeting' ? 'Meeting request' : 'Your application to Acme'}</h2>
      <dl>
        {booking.kind === 'reserve' && <><dt>When</dt><dd>{booking.time} · {booking.room}</dd></>}
        {booking.kind === 'cv' && <><dt>CV</dt><dd dir="auto">{booking.fileName}</dd></>}
        {[...booking.flow, ...(k === 'cv' && !booking.flow.includes('message') ? ['message' as const] : [])].map(f => <span key={f} style={{ display: 'contents' }}><dt>{LABELS[f]}</dt><dd dir="auto">{booking[f] || '—'}</dd></span>)}
      </dl>
      <p className="note">{k === 'reserve' ? 'Saying yes sends these details to Acme to manage your reservation'
        : k === 'meeting' ? 'Saying yes sends these details to the Acme team so they can get back to you'
          : 'Saying yes sends your CV and these details to Acme’s recruiting team'}
        {' '}(Moroccan law 09-08). The AI agent never sees them.</p>
      <div className="row">
        <button type="button" className="p" disabled={sending} onClick={onYes}>
          {sending ? (k === 'reserve' ? 'Reserving…' : 'Sending…') : k === 'reserve' ? 'Yes, reserve my place' : 'Yes, send it'}</button>
        <button type="button" disabled={sending} onClick={onEdit}><Pencil size={15} strokeWidth={1.8} className="mark" aria-hidden="true" />Change</button>
        <button type="button" disabled={sending} onClick={onCancel}><X size={15} strokeWidth={1.8} className="mark" aria-hidden="true" />Cancel</button>
      </div>
    </div>
  )
}
