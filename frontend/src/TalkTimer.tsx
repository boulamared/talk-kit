// The speaker's clock: the talk's three parts, a countdown for the part in progress and
// for the whole talk. It lives on this device only (kept in localStorage, so a reload keeps the time) and shows
// nothing on the big screen.
import { useEffect, useState } from 'react'

const KEY = 'aem-talk-timer'
const PARTS: [string, number][] = [['The talk', 20], ['The app', 10], ['Questions', 10]]
const TOTAL = PARTS.reduce((n, [, m]) => n + m, 0)
type State = { part: number; partAt: number; elapsed: number; since: number | null }
const FRESH: State = { part: 0, partAt: 0, elapsed: 0, since: null }

function read(): State {
  try {
    const v = JSON.parse(localStorage.getItem(KEY) ?? 'null')
    if (v && Number.isInteger(v.part) && v.part >= 0 && v.part < PARTS.length && Number.isFinite(v.elapsed) && Number.isFinite(v.partAt)) return v
  } catch { /* a first visit, or a value we do not know */ }
  return FRESH
}

const clock = (ms: number) => {
  const s = Math.floor(Math.abs(ms) / 1000)
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

export function TalkTimer() {
  const [t, setT] = useState(read)
  const [now, setNow] = useState(() => Date.now())
  const [armed, setArmed] = useState(false)
  useEffect(() => { try { localStorage.setItem(KEY, JSON.stringify(t)) } catch { /* private mode */ } }, [t])
  useEffect(() => {
    if (t.since == null) return
    const id = setInterval(() => setNow(Date.now()), 250)
    return () => clearInterval(id)
  }, [t.since])
  useEffect(() => { if (armed) { const id = setTimeout(() => setArmed(false), 3000); return () => clearTimeout(id) } }, [armed])

  const running = t.since != null
  const elapsed = t.elapsed + (running ? Math.max(0, now - t.since!) : 0)
  const [name, minutes] = PARTS[t.part]
  const left = minutes * 60000 - (elapsed - t.partAt)
  const totalLeft = TOTAL * 60000 - elapsed
  const tone = left < 0 ? 'over' : left <= 120000 ? 'warn' : 'ok'
  const share = Math.min(1, Math.max(0, (elapsed - t.partAt) / (minutes * 60000)))

  const toggle = () => {
    const at = Date.now()
    setNow(at)
    setT(running ? { ...t, elapsed, since: null } : { ...t, since: at })
  }
  const next = () => setT({ ...t, elapsed, since: running ? Date.now() : null, part: t.part + 1, partAt: elapsed })
  const reset = () => { if (!armed) { setArmed(true); return } setArmed(false); setT(FRESH) }

  return (
    <section className={'talktimer ' + tone} aria-label="Talk timer">
      <div className="tt-main" role="timer">
        <span className="tt-part">{name} · {minutes} min</span>
        <b className="tt-left">{left < 0 ? '+' : ''}{clock(left)}</b>
        <span className="tt-note">{left < 0 ? 'over time' : 'left in this part'} · {totalLeft < 0 ? clock(totalLeft) + ' over' : clock(totalLeft)} for the whole talk</span>
      </div>
      <div className="tt-bar" aria-hidden="true"><i style={{ width: share * 100 + '%' }} /></div>
      <div className="row">
        <button className="p" type="button" onClick={toggle}>{running ? 'Pause' : elapsed > 0 ? 'Resume' : 'Start'}</button>
        <button className="chip" type="button" onClick={next} disabled={t.part >= PARTS.length - 1}>
          Next part{t.part < PARTS.length - 1 ? ': ' + PARTS[t.part + 1][0] : ''}</button>
        <button className="chip" type="button" onClick={reset} disabled={elapsed === 0 && t.part === 0}>{armed ? 'Sure? Reset' : 'Reset'}</button>
      </div>
    </section>
  )
}
