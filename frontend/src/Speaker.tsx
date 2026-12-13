import { useEffect, useState, type FormEvent } from 'react'
import { unlockScreen } from './access'
import { BrandLogo } from './BrandLogo'
import { api, type A2uiMessage, type Poll, type Snapshot } from './api'
import { DraftPanel, Preview, useSlideDraft } from './AskTheDeck'
import { Applications } from './Applications'
import { DoorControls } from './DoorControls'
import { Chart } from './Generated'
import { Remote } from './Remote'
import { TalkTimer } from './TalkTimer'
import { BY_DOORS, speakerHeaders } from './deck/slides'
import QRCode from 'qrcode'
import { joinUrl } from './joinCode'

type Question = { id: number; text: string; at: number; picked: boolean }

export function Speaker({ polls, live }: { polls: Poll[]; live: Snapshot | null }) {
  const [typed, setKey] = useState(() => sessionStorage.getItem('speakerKey') ?? '')
  const [entered, setEntered] = useState(() => !!sessionStorage.getItem('speakerKey'))
  const [questions, setQuestions] = useState<Question[] | null>(null)
  const [error, setError] = useState('')
  // while the doors are open, the browser holding the speaker's pass needs no key, like the big screen
  const byDoors = !entered && !!live?.door?.locked && live.door.open
  const key = byDoors ? BY_DOORS : typed

  const load = () => api<Question[]>('/speaker/questions', undefined, speakerHeaders(key))
    .then(async list => {
      if (key !== BY_DOORS) {
        if (!questions) await unlockScreen(key)
        sessionStorage.setItem('speakerKey', key); setEntered(true)
      }
      setQuestions(list); setError('')
    })
    .catch(e => { if (key === BY_DOORS) setQuestions(null); else setError(e.message) })

  useEffect(() => { if (byDoors || (key && (questions || entered))) void load() }, [live?.questionCount, byDoors])
  // the doors closed under a view opened by them: back to the key
  useEffect(() => { if (!byDoors && !entered) setQuestions(null) }, [byDoors, entered])

  if (!questions) {
    const unlock = (e: FormEvent) => { e.preventDefault(); void load() }
    return (
      <main>
        <BrandLogo />
        <p className="k">Speaker view</p>
        <h1>Enter the speaker key</h1>
        <form onSubmit={unlock}>
          <input type="password" value={typed} onChange={e => setKey(e.target.value)} aria-label="Speaker key" autoComplete="off" />
          <button className="p" type="submit">Open</button>
        </form>
        {error && <p className="error">{error}</p>}
      </main>
    )
  }

  return (
    <main>
      <BrandLogo />
      <p className="k">Speaker view</p>
      <h1>Remote and inbox</h1>
      {error && <p className="error">{error}</p>}
      <TalkTimer />
      <Remote polls={polls} live={live} speakerKey={key} />
      {live?.door?.locked && <DoorControls door={live.door} speakerKey={key} />}
      {live?.results && live.state.open && <Chart results={live.results} style="bars" highlight={0} />}
      <OpenQuestion live={live} speakerKey={key} />
      <UsageRecap live={live} speakerKey={key} />
      <Inbox questions={questions} live={live} speakerKey={key} />
      <Reservations live={live} speakerKey={key} />
      <Applications speakerKey={key} />
      <a className="note" href="#slides">Open the slides</a>
    </main>
  )
}

function Inbox({ questions, live, speakerKey }: { questions: Question[]; live: Snapshot | null; speakerKey: string }) {
  const [copied, setCopied] = useState(false)
  const slide = useSlideDraft(live, speakerKey)
  const drafting = slide.view?.draft?.status === 'drafting'
  const on = (text: string) => !!live?.picked?.includes(text)
  return (
    <>
      <DraftPanel {...slide} />
      <h2>Questions from the room</h2>
      {questions.length === 0 && <p className="note">No question yet.</p>}
      {questions.map(q => (
        <div className="q" key={q.id}>
          <span dir="auto">{q.text}</span>
          <button className="chip" aria-pressed={on(q.text)} onClick={() => api('/speaker/questions/pick', { questionId: q.id, picked: !on(q.text) }, speakerHeaders(speakerKey)).catch(() => undefined)}>{on(q.text) ? 'Hide from screen' : 'Show on screen'}</button>
          <button className="chip" disabled={drafting} onClick={() => slide.act('', { questionId: q.id })}>Draft a slide</button>
        </div>
      ))}
      {questions.length > 0 && (
        <div className="row">
          <button onClick={() => navigator.clipboard?.writeText(questions.map((q, i) => `${i + 1}. ${q.text}`).join('\n'))
            .then(() => setCopied(true))}>{copied ? 'Copied' : 'Copy all questions'}</button>
        </div>
      )}
    </>
  )
}

type Board = { status: string; source: string | null; themes: { label: string; count: number }[]; quotes: string[]
  kept: number; dropped: number; setAside: string[]; of: number }
type OpinionView = { state: { open: boolean; count: number; q: string }; answers: { id: number; text: string }[]; draft: Board | null; shown: boolean }

/** The open question: open it, close it, let the AI sort the answers, read the draft, and only then show it. */
function OpenQuestion({ live, speakerKey }: { live: Snapshot | null; speakerKey: string }) {
  const auth = speakerHeaders(speakerKey)
  const [view, setView] = useState<OpinionView | null>(null)
  const [error, setError] = useState('')
  const refresh = () => api<OpinionView>('/speaker/opinions', undefined, auth).then(v => { setView(v); setError('') }).catch(e => setError(e.message))
  // the live snapshot changes whenever an answer arrives or the sorting finishes
  useEffect(() => { void refresh() }, [live?.version])
  const act = (path: string, body: unknown = {}) => api('/speaker/opinions/' + path, body, auth).then(refresh).catch(e => setError(e.message))
  if (!view) return null
  const { state, draft } = view
  const sorting = draft?.status === 'generating'
  return (
    <>
      <h2>Open question</h2>
      <p className="note" dir="auto">{state.q}</p>
      <div className="row">
        <button className={state.open ? '' : 'p'} onClick={() => void act('open', { on: !state.open })}>{state.open ? 'Stop answers' : 'Open answers'}</button>
        <button disabled={sorting || view.answers.length === 0} onClick={() => void act('sort')}>
          {sorting ? 'Sorting…' : draft ? 'Sort again' : 'Sort the answers'}</button>
        {draft?.status === 'ready' && <button className={view.shown ? '' : 'p'} onClick={() => void act('show', { on: !view.shown })}>
          {view.shown ? 'Hide from the screen' : 'Show on the screen'}</button>}
        <button onClick={() => { if (window.confirm('Delete every answer?')) void act('clear') }}>Clear</button>
      </div>
      <p className="note">{state.count} answer{state.count === 1 ? '' : 's'}{state.open ? ' · open' : ' · closed'}</p>
      {error && <p className="error">{error}</p>}
      {draft?.status === 'ready' && (
        <div className="q" style={{ display: 'block' }}>
          <p className="note">Draft{draft.source === 'standard' ? ' (no AI: nothing sorted or removed)' : ' sorted by an AI model'} · {draft.kept} kept, {draft.dropped} set aside</p>
          <ul>{draft.themes.map(t => <li key={t.label}><b>{t.count}</b> {t.label}</li>)}</ul>
          {draft.quotes.map(t => <blockquote key={t} dir="auto">“{t}”</blockquote>)}
          {draft.setAside.length > 0 && <details><summary>Set aside ({draft.setAside.length})</summary>
            <ul>{draft.setAside.map(t => <li key={t} dir="auto">{t}</li>)}</ul></details>}
        </div>
      )}
      {!draft && view.answers.slice(0, 5).map(a => <div className="q" key={a.id}><span dir="auto">{a.text}</span></div>)}
    </>
  )
}

type Line = { label: string; count: number }
type UsageBoard = { status: string; source: string | null; headline: string | null; ideas: { title: string; text: string }[]
  facts: { people: number; messages: number; taps: number; features: Line[]; languages: Line[]; unanswered: number; blocked: number; failed: number; asks: string[] } }
type UsageView = { draft: UsageBoard | null; preview: A2uiMessage | null; shown: boolean }

/**
 * The usage slide before the questions: the companion reads how the room used it tonight and drafts what its next
 * version should do better. The speaker reads the draft, with what went unanswered, and only then shows it.
 */
function UsageRecap({ live, speakerKey }: { live: Snapshot | null; speakerKey: string }) {
  const auth = speakerHeaders(speakerKey)
  const [view, setView] = useState<UsageView | null>(null)
  const [error, setError] = useState('')
  const refresh = () => api<UsageView>('/speaker/usage', undefined, auth).then(v => { setView(v); setError('') }).catch(e => setError(e.message))
  useEffect(() => { void refresh() }, [live?.version])
  const act = (path: string, body: unknown = {}) => api<UsageView>('/speaker/usage/' + path, body, auth)
    .then(v => { setView(v); setError('') }).catch(e => setError(e.message))
  if (!view) return null
  const { draft } = view
  const reading = draft?.status === 'generating'
  const f = draft?.facts
  return (
    <>
      <h2>How the room used the companion</h2>
      <div className="row">
        <button className={draft ? '' : 'p'} disabled={reading} onClick={() => void act('read')}>
          {reading ? 'Reading…' : draft ? 'Read again' : 'Read the night'}</button>
        {draft?.status === 'ready' && <button className={view.shown ? '' : 'p'} onClick={() => void act('show', { on: !view.shown })}>
          {view.shown ? 'Hide from the screen' : 'Show on the screen'}</button>}
        <button onClick={() => { if (window.confirm('Forget how the companion was used so far (after a rehearsal)?')) void act('clear') }}>Clear</button>
      </div>
      {error && <p className="error">{error}</p>}
      {f && <p className="note">{f.people} people · {f.messages} messages · {f.taps} taps · {f.unanswered} unanswered · {f.blocked} stopped by the guard · {f.failed} failed
        {draft?.status === 'ready' && (draft.source === 'ai' ? ' · conclusions by the companion' : ' · standard conclusions (no AI)')}
        {' · '}{view.shown ? 'on the big screen now' : 'only you can see this'}</p>}
      {draft?.status === 'ready' && view.preview && <Preview message={view.preview} className="usageboard" />}
      {f && f.asks.length > 0 && <details><summary>What it could not answer ({f.asks.length}), for your eyes only</summary>
        <ul>{f.asks.map((t, i) => <li key={i} dir="auto">{t}</li>)}</ul></details>}
    </>
  )
}

type ReservationStatus = { workshops: { sessionId: string; title: string; reserved: number; seats: number }[]; sheet: boolean; waiting: number; channel?: string }

/** Places taken per workshop, whether they reached the ops sheet, and the QR code of the stand page. */
function Reservations({ live, speakerKey }: { live: Snapshot | null; speakerKey: string }) {
  const [status, setStatus] = useState<ReservationStatus | null>(null)
  const [qr, setQr] = useState('')
  const page = joinUrl + '#programme'
  useEffect(() => { void QRCode.toDataURL(page, { margin: 1, width: 480 }).then(setQr) }, [page])
  useEffect(() => {
    api<ReservationStatus>('/speaker/reservations', undefined, speakerHeaders(speakerKey)).then(setStatus).catch(() => undefined)
  }, [live?.version, speakerKey])
  return (
    <>
      <h2>Workshop reservations</h2>
      {status?.workshops.map(w => <p key={w.sessionId}><b>{w.title}</b>: {w.reserved} of {w.seats} places</p>)}
      {status && <p className="note">{!status.sheet ? 'No ops sheet is set (GOOGLE_* or OPS_SHEET_URL): reservations, meeting requests and CVs are kept on this server only.'
        : (status.waiting === 0 ? 'Everything has reached the ops sheet' : status.waiting + ' waiting to reach the ops sheet (retried every minute)')
          + (status.channel ? ', through ' + status.channel + '.' : '.')}</p>}
      <div className="standqr">
        {qr && <img src={qr} alt={'QR code of the stand page: ' + page} />}
        <div><p>Stand page: <a href={page} target="_blank" rel="noreferrer">{page}</a></p>
          <p className="note">Print this code for the stand. The page works without the event code.</p>
          {qr && <a className="btn" href={qr} download="programme-qr.png">Download the QR code</a>}</div>
      </div>
    </>
  )
}
