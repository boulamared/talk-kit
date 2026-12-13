// "/agent": a sheet over the chat with your own agent: whether it sleeps, thinks, calls a tool or waits for your tap,
// the steps of your last turns (the guard, the model, each tool and the service that carried it) and what it used.
// It shows only the agent of this phone.
import { X } from 'lucide-react'
import { useEffect, useState } from 'react'
import { api, type MyAgent as Mine } from './api'
import { Companion, type Mood } from './Companion'

const STATUS: Record<string, [string, Mood]> = {
  idle: ['Resting', 'idle'], queued: ['In the queue for a free slot', 'listening'], guard: ['The guard is reading your message', 'listening'],
  thinking: ['Thinking about what to do', 'thinking'], tool: ['Calling a tool', 'thinking'], drawing: ['Drawing your screen', 'thinking'],
  waiting: ['Waiting for your tap', 'listening'], stopped: ['The guard stopped your last message', 'angry'], failed: ['Could not answer', 'stuck'],
}
const KIND: Record<string, string> = { guard: 'Front guard', model: 'The model', tool: 'Tool', app: 'A2UI screen' }

export function MyAgent({ onClose }: { onClose: () => void }) {
  const [me, setMe] = useState<Mine | null>(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let stopped = false
    let timer = 0
    const poll = async () => {
      try {
        const next = await api<Mine>('/agent/me')
        if (!stopped) { setMe(next); setError('') }
      } catch (e) {
        if (!stopped) setError(e instanceof Error ? e.message : 'Not available.')
      }
      if (!stopped) timer = window.setTimeout(poll, 1000)
    }
    void poll()
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    window.addEventListener('keydown', key)
    return () => { stopped = true; window.clearTimeout(timer); window.removeEventListener('keydown', key) }
  }, [onClose])

  const [label, mood] = me ? STATUS[me.status] ?? [me.status, 'idle' as Mood] : ['Looking for your agent…', 'idle' as Mood]
  const busy = me && !['idle', 'stopped', 'failed', 'waiting'].includes(me.status)
  return (
    <div className="myagent" role="dialog" aria-label="Your agent">
      <div className="mysheet">
        <div className="myhead">
          <Companion mood={mood} size={56} />
          <div>
            <p className="k">{me?.name ?? 'Your agent'}</p>
            <h2>{label}</h2>
            {me && me.doing && <p className="mydoing">{me.doing}{busy ? ' · ' + Math.max(0, Math.round((me.now - me.since) / 1000)) + ' s' : ''}</p>}
          </div>
          <button type="button" className="round" aria-label="Close" onClick={onClose}><X size={20} aria-hidden="true" /></button>
        </div>
        {error && <p className="problem">{error}</p>}
        {me && !me.name && <p className="mynone">Your agent is asleep. Write to it and it wakes up.{!me.modelOn && ' (Chat is off right now.)'}</p>}
        {me?.name && (
          <>
            <div className="mycounts">
              <div><b>{me.turns}</b><span>{me.turns === 1 ? 'turn' : 'turns'}</span></div>
              <div><b>{me.toolCalls}</b><span>tool calls</span></div>
              <div><b>{me.blocked}</b><span>stopped by the guard</span></div>
            </div>
            {me.tools.length > 0 && (
              <p className="mytools">{me.tools.map(t => <span key={t.label} className="chip">{t.label} × {t.count}</span>)}</p>
            )}
            <h3>Its last steps</h3>
            <ol className="mysteps">
              {[...me.steps].reverse().map((s, i) => (
                <li key={s.at + ':' + i} className={'mystep ' + s.kind + (s.ok === false ? ' bad' : '')}>
                  <div><b>{s.kind === 'tool' ? s.label : KIND[s.kind] ?? s.label}</b>
                    {s.service && s.kind === 'tool' && <span className="chip">{s.service.split(' · ')[1] ?? 'MCP'}</span>}
                    {s.ms != null && <em>{s.ms} ms</em>}</div>
                  {s.note && <p>{s.note}</p>}
                </li>
              ))}
              {me.steps.length === 0 && <li className="mynone">No step yet.</li>}
            </ol>
          </>
        )}
      </div>
    </div>
  )
}
