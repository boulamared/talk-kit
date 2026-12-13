// The fleet screen, for a second display: every phone has a front agent of its own, and this shows how many are
// awake, what each is doing right now (the guard reading, the model deciding, a tool over MCP, a screen being drawn,
// waiting for a human tap) and how full the model's slots are. It shows names and steps only: no message, no person.
import { useEffect, useState, type FormEvent } from 'react'
import { BrandLogo } from './BrandLogo'
import { api, type FleetAgent, type FleetView } from './api'
import { BY_DOORS, speakerHeaders } from './deck/slides'
import './fleet.css'

const STATUS: Record<FleetAgent['status'], string> = {
  queued: 'In the queue', guard: 'Guard reading', thinking: 'Thinking', tool: 'Calling a tool', drawing: 'Drawing a screen',
  waiting: 'Waiting for a tap', stopped: 'Stopped by the guard', failed: 'Failed', idle: 'Idle',
}

function useFleet(key: string) {
  const [view, setView] = useState<FleetView | null>(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let stopped = false
    let timer = 0
    const poll = async () => {
      try {
        const next = await api<FleetView>('/speaker/fleet', undefined, speakerHeaders(key || BY_DOORS))
        if (!stopped) { setView(next); setError('') }
      } catch (e) {
        if (!stopped) setError(e instanceof Error ? e.message : 'Not available.')
      }
      if (!stopped) timer = window.setTimeout(poll, 1000)
    }
    void poll()
    return () => { stopped = true; window.clearTimeout(timer) }
  }, [key])
  return { view, error }
}

export function FleetScreen() {
  const [key, setKey] = useState(() => sessionStorage.getItem('speakerKey') ?? '')
  const [draft, setDraft] = useState('')
  const { view, error } = useFleet(key)
  useEffect(() => { if (view && key) sessionStorage.setItem('speakerKey', key) }, [view, key])

  if (!view) {
    const open = (e: FormEvent) => { e.preventDefault(); setKey(draft.trim()); setDraft('') }
    return (
      <div className="fleet fleetlock">
        <BrandLogo className="large" />
        <h1>The agents in the room</h1>
        {error ? (
          <form onSubmit={open}>
            <p>Open it with the speaker key, or on the browser where you unlocked the speaker console.</p>
            <input type="password" autoFocus value={draft} onChange={e => setDraft(e.target.value)} placeholder="Speaker key" aria-label="Speaker key" autoComplete="off" />
            <button type="submit">Open</button>
            {key && <p className="bad">{error}</p>}
          </form>
        ) : <p>Counting the agents…</p>}
      </div>
    )
  }

  const t = view.totals
  const stats: [number, string, string][] = [
    [t.connections, 'connected', 'phones and screens'],
    [t.awake, 'agents awake', 'have talked tonight'],
    [t.working, 'working now', 'in a turn'],
    [t.waiting, 'waiting for a tap', 'a human decides'],
    [t.blocked, 'stopped by the guard', 'never reached a model'],
  ]
  const full = t.capacity > 0 ? Math.min(100, Math.round((t.busy / t.capacity) * 100)) : 0
  const mostCalls = Math.max(1, ...view.services.map(s => s.count))
  return (
    <div className="fleet">
      <div className="fhead">
        <BrandLogo />
        <div><p className="k">DemoConf · live</p><h1>The agents in the room</h1></div>
        {!view.modelOn && <span className="nomodel">No model connected: nobody can chat</span>}
      </div>
      <section className="stats" aria-label="Totals">
        {stats.map(([n, label, sub]) => (
          <div key={label}><b>{n}</b><span>{label}</span><small>{sub}</small></div>
        ))}
      </section>
      <section className="load" aria-label="Model slots">
        <span>Model slots in use</span>
        <div className="bar"><i style={{ width: full + '%' }} className={full >= 90 ? 'hot' : ''} /></div>
        <strong>{t.busy} / {t.capacity}</strong>
        <span className="queue">{t.queued > 0 ? t.queued + ' waiting in the queue' : 'no queue'}</span>
        <span className="queue">{t.turns} turns · {t.toolCalls} tool calls</span>
      </section>
      <div className="body">
        <section className="grid" aria-label="Agents">
          {view.agents.length === 0 && <p className="empty">No agent has woken up yet. They start when someone writes to the companion.</p>}
          {view.agents.map(a => (
            <article key={a.name} className={'agent ' + a.status}>
              <div className="ahead"><b>{a.name}</b><em>{STATUS[a.status]}</em></div>
              <p>{a.doing || (a.turns ? 'ready' : '')}</p>
              <div className="afoot"><span>{a.turns} {a.turns === 1 ? 'turn' : 'turns'}</span>{a.status !== 'idle' && <span>{Math.max(0, Math.round((view.now - a.since) / 1000))} s</span>}</div>
            </article>
          ))}
          {t.awake > view.agents.length && <p className="more">+ {t.awake - view.agents.length} more, mostly idle</p>}
        </section>
        <aside className="services" aria-label="Busiest services">
          <h2>Busiest services</h2>
          {view.services.length === 0 && <p className="empty">No tool has been called yet.</p>}
          {view.services.map(s => (
            <div key={s.label}><span>{s.label}</span><i style={{ width: (s.count / mostCalls) * 100 + '%' }} /><b>{s.count}</b></div>
          ))}
        </aside>
      </div>
    </div>
  )
}
