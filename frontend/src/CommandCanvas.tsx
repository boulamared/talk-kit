// The command center's canvas, drawn like a workflow editor: the main flow runs left to right (the message, the guard,
// the agent, the screen, the answer), what the agent leans on hangs below it on dashed wires (the model, its memory,
// the tools over MCP) and who it talks to sits above (other teams' agents over A2A, and the person who says yes).
// Every node lights only when the run's own events say the loop reached it.
import { useEffect, useRef, useState } from 'react'
import type { CommandEvent, CommandRun } from './api'
import { Companion, type Mood } from './Companion'

/** main: the flow. sub: hangs below the agent. up: sits above it. */
type Kind = 'main' | 'trigger' | 'agent' | 'sub' | 'up'
type Node = { id: string; x: number; y: number; w: number; h: number; title: string; sub: string; kind: Kind; icon: string; tone: string }

const WIDTH = 1240
const HEIGHT = 760

// small line drawings, 24 by 24
const ICON: Record<string, string> = {
  message: 'M4 5h16v11H9l-5 4z',
  shield: 'M12 3l8 3v6c0 5-3.5 8-8 9-4.500-1-8-4-8-9V6zM8.5 12l2.500 2.500 4.500-5',
  screen: 'M3 5h18v14H3zM3 9h18M7 13h6M7 16h4',
  reply: 'M10 7L5 12l5 5M5 12h9a5 5 0 0 1 5 5v1',
  hand: 'M9 11V5.500a1.500 1.500 0 0 1 3 0V10l5 1.200a2 2 0 0 1 1.500 2.300L17.500 20h-6L7 14.500a1.500 1.500 0 0 1 2-2z',
  spark: 'M12 3l2 6 6 3-6 3-2 6-2-6-6-3 6-3z',
  memory: 'M4 6c0-4 16-4 16 0s-16 4-16 0zM4 6v12c0 4 16 4 16 0V6M4 12c0 4 16 4 16 0',
  votes: 'M5 20V11M12 20V4M19 20v-6',
  questions: 'M9 9a3 3 0 1 1 4.500 2.600c-1 .600-1.500 1.200-1.500 2.400M12 18v.200',
  talk: 'M4 4h16v11H4zM12 15v5M8 20h8',
  weather: 'M7 18h10a4 4 0 0 0 .500-8A6 6 0 0 0 6 11a3.500 3.500 0 0 0 1 7z',
  company: 'M5 21V4h9v17M14 9h5v12M3 21h18M8 8h3M8 12h3M8 16h3',
  programme: 'M4 6h16v14H4zM4 10h16M8 3v5M16 3v5',
  invoices: 'M6 3h12v18l-3-2-3 2-3-2-3 2zM9 8h6M9 12h6',
  shop: 'M5 8h14l-1 13H6zM9 8V6a3 3 0 0 1 6 0v2',
  fun: 'M8 9h8a5 5 0 0 1 1 10l-3-2h-4l-3 2A5 5 0 0 1 8 9zM8 12v4M6 14h4M16 13v.200M18 15v.200',
  more: 'M5 12h.200M12 12h.200M19 12h.200',
  careers: 'M3 8h18v12H3zM9 8V5h6v3M3 13h18',
  events: 'M3 7h18v3a2 2 0 0 0 0 4v3H3v-3a2 2 0 0 0 0-4zM14 7v10',
}

const node = (id: string, x: number, y: number, title: string, sub: string, kind: Kind, icon: string, tone: string): Node => {
  const [w, h] = kind === 'agent' ? [270, 124] : kind === 'sub' ? [84, 84] : [96, 96]
  return { id, x, y, w, h, title, sub, kind, icon, tone }
}

const MCP: [string, string][] = [['votes', 'Votes'], ['questions', 'Questions'], ['talk', 'Talk'], ['weather', 'Weather'], ['company', 'Acme'],
  ['programme', 'Programme'], ['invoices', 'Invoices'], ['shop', 'Shop'], ['fun', 'Games'], ['more', 'Other']]
const A2A: [string, string][] = [['invoices', 'Invoices'], ['shop', 'Shop'], ['careers', 'Careers'], ['events', 'Events']]

export const NODES: Node[] = [
  node('you', 84, 270, 'Message', 'you type it', 'trigger', 'message', 'orange'),
  node('guard', 244, 270, 'Guard', 'reads it first', 'main', 'shield', 'yellow'),
  node('agent', 530, 270, 'Front agent', 'decides the steps', 'agent', 'spark', 'coral'),
  node('a2ui', 884, 270, 'Screen', 'A2UI', 'main', 'screen', 'green'),
  node('answer', 1076, 270, 'Answer', 'back to you', 'main', 'reply', 'green'),
  node('human', 250, 66, 'Your yes', 'a human tap', 'main', 'hand', 'purple'),
  ...A2A.map(([m, t], i) => node('a2a:' + m, 724 + i * 144, 66, t, 'agent · A2A', 'up', m, 'purple')),
  node('model', 70, 496, 'Model', 'the LLM', 'sub', 'spark', 'coral'),
  node('memory', 214, 496, 'Memory', 'this chat', 'sub', 'memory', 'grey'),
  // the tools hang in two staggered rows, so every wire has room to pass
  ...MCP.map(([m, t], i) => node('svc:' + m, 364 + Math.floor(i / 2) * 182 + (i % 2) * 91, i % 2 ? 654 : 496, t, 'MCP', 'sub', m, 'blue')),
]
const BY_ID = new Map(NODES.map(n => [n.id, n]))

const EDGES: [string, string][] = [
  ['you', 'guard'], ['guard', 'agent'], ['agent', 'a2ui'], ['a2ui', 'answer'], ['agent', 'human'],
  ...NODES.filter(n => n.kind === 'sub' || n.kind === 'up').map(n => ['agent', n.id] as [string, string]),
]

/** The agent's connectors: where each family of wires leaves it, as in a workflow editor. */
const PORT = { model: -95, memory: -30, tools: 80, human: -80, agents: 80 }

function edgePath(from: string, to: string): string {
  const a = BY_ID.get(from)!, b = BY_ID.get(to)!
  if (to === 'agent' && from !== 'guard') return edgePath(to, from)
  if (b.kind === 'sub') {
    const x = a.x + (to === 'model' ? PORT.model : to === 'memory' ? PORT.memory : PORT.tools)
    const y1 = a.y + a.h / 2, y2 = b.y - b.h / 2
    return `M${x},${y1} C${x},${y1 + 80} ${b.x},${y2 - 80} ${b.x},${y2}`
  }
  if (b.kind === 'up' || to === 'human') {
    const x = a.x + (to === 'human' ? PORT.human : PORT.agents)
    const y1 = a.y - a.h / 2, y2 = b.y + b.h / 2
    return `M${x},${y1} C${x},${y1 - 60} ${b.x},${y2 + 60} ${b.x},${y2}`
  }
  const x1 = a.x + a.w / 2, x2 = b.x - b.w / 2
  const mx = (x1 + x2) / 2
  return `M${x1},${a.y} C${mx},${a.y} ${mx},${b.y} ${x2},${b.y}`
}

/** The wires an event travels, and whether it goes back along them. */
function routes(e: CommandEvent): { edge: [string, string]; back: boolean }[] {
  const go = (a: string, b: string, back = false) => ({ edge: [a, b] as [string, string], back })
  const end = e.phase === 'end'
  if (e.node === 'you' || e.phase === 'mood') return []
  if (e.node === 'guard') return [end ? go('guard', 'agent') : go('you', 'guard')]
  // each call to the model carries the rules, the conversation so far and the message
  if (e.node === 'agent') return end ? [go('agent', 'model', true)] : [go('agent', 'model'), go('agent', 'memory')]
  if (e.node === 'answer') return [go('agent', 'a2ui'), go('a2ui', 'answer')]
  if (e.node === 'a2ui') return [go('agent', 'a2ui')]
  return [go('agent', e.node, end)]
}

/** The path of a pulse: along the wire, from its far end when it comes back. */
type Pulse = { key: string; path: string; tone: string; back: boolean }

function mood(run: CommandRun | null): Mood {
  if (!run) return 'idle'
  if (run.mood) return run.mood as Mood
  return run.status === 'running' ? 'thinking' : run.status === 'waiting' ? 'listening' : 'idle'
}

type State = { active: number; done: boolean; bad: boolean; last?: CommandEvent; times: number }

/** How long each step stays the newest one: a tool can answer in milliseconds, and the room has to see it happen. */
const STEP = 650

export function CommandCanvas({ run }: { run: CommandRun | null }) {
  const events = (run?.events ?? []).filter(e => e.phase !== 'mood')
  // the canvas plays the events one after the other, in the order they happened; what was there when it opened is not replayed
  const [played, setPlayed] = useState(() => ({ id: run?.id ?? null, n: events.length }))
  const count = run && played.id === run.id ? Math.min(played.n, events.length) : 0
  const last = useRef(0)
  useEffect(() => {
    if (!run) return
    if (played.id !== run.id) { setPlayed({ id: run.id, n: 0 }); return }
    if (played.n >= events.length) return
    const wait = Math.max(0, last.current + STEP - Date.now())
    const timer = window.setTimeout(() => { last.current = Date.now(); setPlayed(p => ({ id: p.id, n: p.n + 1 })) }, wait)
    return () => window.clearTimeout(timer)
  }, [run?.id, played, events.length])
  const [settled, setSettled] = useState(true)
  useEffect(() => {
    setSettled(false)
    const timer = window.setTimeout(() => setSettled(true), STEP)
    return () => window.clearTimeout(timer)
  }, [run?.id, count])
  const playing = !!run && (count < events.length || !settled)
  const visible = events.slice(0, count)
  const head = playing ? visible[visible.length - 1] : undefined

  // each step, as it plays, sends a pulse down its wires
  const [pulses, setPulses] = useState<Pulse[]>([])
  const pulsed = useRef({ id: run?.id ?? null, n: events.length })
  useEffect(() => {
    if (!run) { pulsed.current = { id: null, n: 0 }; return }
    if (pulsed.current.id !== run.id) pulsed.current = { id: run.id, n: 0 }
    if (count <= pulsed.current.n) return
    const fresh = events.slice(pulsed.current.n, count)
    pulsed.current.n = count
    // a refused message sends nothing past the guard
    const refused = events.slice(0, count).some(e => e.node === 'guard' && e.ok === false)
    const added: Pulse[] = fresh.filter(e => !refused || (e.node === 'guard' && e.phase === 'start')).flatMap(e => routes(e).map((r, i) => ({
      key: run.id + ':' + e.n + ':' + i, path: edgePath(...r.edge), back: r.back, tone: e.via ?? 'main',
    })))
    if (!added.length) return
    setPulses(p => [...p, ...added].slice(-14))
    // the timer is not cancelled by the next step: each pulse leaves on its own
    const keys = new Set(added.map(p => p.key))
    window.setTimeout(() => setPulses(p => p.filter(x => !keys.has(x.key))), 1100)
  }, [run?.id, count])

  const state = new Map<string, State>()
  const lit = new Set<string>()
  const touch = (id: string, e: CommandEvent) => {
    const s = state.get(id) ?? { active: 0, done: false, bad: false, times: 0 }
    if (e.phase === 'start') s.active++
    if (e.phase === 'end') { s.active = Math.max(0, s.active - 1); s.done = true; s.times++; if (e.ok === false) s.bad = true }
    s.last = e
    state.set(id, s)
  }
  // a message the guard refused goes no further: only the way to the guard lights
  const stopped = !!visible.some(e => e.node === 'guard' && e.ok === false)
  for (const e of visible) {
    if (stopped && e.node !== 'guard') continue
    touch(e.node, e)
    if (e.node === 'agent') { touch('model', e); touch('memory', e) }
    if (!(stopped && e.phase === 'end')) for (const r of routes(e)) lit.add(r.edge.join('>'))
  }
  if (run) state.set('you', { active: 0, done: true, bad: false, times: 1 })
  const running = run?.status === 'running' || playing
  // a run that is over leaves nothing spinning, except the wait for a person
  if (run && !running) state.forEach((s, id) => { if (!(id === 'human' && run.status === 'waiting') && s.active) { s.active = 0; s.done = true } })
  const took = run && !running && run.events.length ? (run.events[run.events.length - 1].at / 1000).toFixed(1) + ' s' : ''

  return (
    <div className="flowbox">
      <div className="flowbar">
        <b>Front agent workflow</b>
        <span className={'flowstatus ' + (stopped ? 'failed' : run?.status ?? '')}>
          {!run ? 'Waiting for a message' : running ? 'Executing…' : run.status === 'waiting' ? 'Paused for your yes'
            : stopped ? 'Stopped by the guard' : run.status === 'failed' ? 'Failed' : 'Succeeded in ' + took}
        </span>
      </div>
      <div className="flow">
        <svg className="flowwires" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} aria-hidden="true">
          {EDGES.map(([f, t]) => {
            const dashed = BY_ID.get(t)!.kind === 'sub' || BY_ID.get(t)!.kind === 'up'
            return <path key={f + t} d={edgePath(f, t)} className={(dashed ? 'dashed ' : '') + (lit.has(f + '>' + t) ? 'on' : '')} />
          })}
          {pulses.map(p => (
            <circle key={p.key} r="9" className={'pulse ' + p.tone + (p.back ? ' back' : '')}>
              <animateMotion dur="0.8s" fill="freeze" path={p.path} keyTimes="0;1" keyPoints={p.back ? '1;0' : '0;1'} calcMode="linear" />
            </circle>
          ))}
        </svg>
        <span className="portlabel" style={{ left: 530 + PORT.model, top: 270 + 70 }}>model</span>
        <span className="portlabel" style={{ left: 530 + PORT.memory, top: 270 + 70 }}>memory</span>
        <span className="portlabel" style={{ left: 530 + PORT.tools, top: 270 + 70 }}>tools</span>
        {Object.entries(PORT).map(([name, dx]) => (
          <i key={name} className="port" style={{ left: 530 + dx, top: 270 + (name === 'human' || name === 'agents' ? -62 : 62) }} />
        ))}
        {NODES.map(n => {
          const s = state.get(n.id)
          const cls = ['fnode', n.kind, 'tone-' + n.tone, s?.active || head?.node === n.id ? 'on' : '', s?.done && !s.active ? 'done' : '', s?.bad ? 'bad' : ''].join(' ')
          const last = s?.last
          const note = n.id === 'you' && run ? run.prompt
            : last?.kind === 'tool' ? last.label + (last.phase === 'end' && last.ms != null ? ' · ' + last.ms + ' ms' : '')
            : n.id === 'guard' && last?.phase === 'end' ? (s?.bad ? 'stopped it' : 'passed') + (last.ms != null ? ' · ' + last.ms + ' ms' : '')
            : n.id === 'model' && s?.times ? s.times + (s.times === 1 ? ' call' : ' calls')
            : n.sub
          return (
            <div key={n.id} className={cls} style={{ left: n.x - n.w / 2, top: n.y - n.h / 2, width: n.w, height: n.h }}>
              {n.kind === 'agent' ? (
                <>
                  <Companion mood={mood(run)} size={68} />
                  <div className="agenttext"><b>{n.title}</b><small>{running ? 'working…' : n.sub}</small></div>
                </>
              ) : (
                <>
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path d={ICON[n.icon]} /></svg>
                  <div className="flabel"><b>{n.title}</b><small>{note}</small></div>
                </>
              )}
              {s?.done && !s.active && <span className="fbadge" aria-hidden="true">{s.bad ? '✕' : '✓'}</span>}
            </div>
          )
        })}
      </div>
    </div>
  )
}
