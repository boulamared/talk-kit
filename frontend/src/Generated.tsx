// Draws the screens the AI designed. The AI chooses components and words; every option label and every
// number here comes from the voting service. Text is rendered as text, never as HTML.
import type { Designed, Poll, RecapData, Results } from './api'
import { votes } from './Bars'
import { CompanionNote } from './Companion'
import { Loader } from './Loading'

type Item = { type?: unknown; text?: unknown; style?: unknown; highlight?: unknown; option?: unknown; first?: unknown; second?: unknown }

const str = (value: unknown, max: number) => (typeof value === 'string' ? value.slice(0, max) : '')
// one colour per option in a donut, in a fixed order; checked for colour-blind separation on both themes
const COLORS = ['#E84137', '#2a78d6', '#c98500', '#1a9e74', '#8A949C', '#7A5C8E']

export function DesignedBy({ screen, what }: { screen?: Designed | null; what: string }) {
  if (!screen) return null
  if (screen.status === 'generating') return <AiThinking label={`The companion is designing the ${what.toLowerCase()}…`} />
  return (
    <p className="by signed">
      <CompanionNote text={screen.source === 'ai'
        ? `${what} designed by the companion in ${((screen.millis ?? 0) / 1000).toFixed(1)} s · options and numbers from the voting service`
        : `Standard ${what.toLowerCase()} (no AI design)`} />
    </p>
  )
}

export function VoteView({ poll, screen, onVote }: { poll: Poll; screen?: Designed | null; onVote?: (n: number) => void }) {
  const ui = (screen?.pollId === poll.id ? screen.ui : null) as { layout?: unknown; hook?: unknown; icons?: unknown } | null
  const layout = ui?.layout === 'grid' || ui?.layout === 'spectrum' ? ui.layout : 'cards'
  const icons = Array.isArray(ui?.icons) ? ui.icons : []
  return (
    <div className="gen">
      {ui?.hook != null && <p className="hook">{str(ui.hook, 120)}</p>}
      <div className={'choices ' + layout}>
        {poll.o.map((option, i) => {
          const content = (
            <>
              <span className="icon" aria-hidden="true">{str(icons[i], 8) || i + 1}</span>
              <span>{option}</span>
            </>
          )
          return onVote
            ? <button key={i} className="choice" onClick={() => onVote(i + 1)}>{content}</button>
            : <div key={i} className="choice">{content}</div>
        })}
      </div>
    </div>
  )
}

export function Chart({ results, style, highlight }: { results: Results; style: unknown; highlight: number }) {
  const lines = results.results.map((line, i) => ({ ...line, i }))
  // one option stands out: the one the design points at, or else whoever leads
  const best = Math.max(0, ...lines.map(l => l.votes || l.percent))
  const strong = (line: { i: number; votes: number; percent: number }) =>
    highlight > 0 ? line.i + 1 === highlight : best > 0 && (line.votes || line.percent) === best
  if (style === 'donut') {
    let from = 0
    const stops = lines.map(line => {
      const to = from + (line.votes / Math.max(1, results.total)) * 100
      const stop = `${COLORS[line.i % COLORS.length]} ${from}% ${to}%`
      from = to
      return stop
    })
    return (
      <div className="donutrow">
        <div className="donut" style={{ background: `conic-gradient(${stops.join(',')})` }}><span>{votes(results.total)}</span></div>
        <ul className="legend">
          {lines.map(line => (
            <li key={line.i} className={strong(line) ? 'hi' : ''}>
              <i style={{ background: COLORS[line.i % COLORS.length] }} />
              <span>{line.option}</span><b>{line.percent}%</b>
            </li>
          ))}
        </ul>
      </div>
    )
  }
  if (style === 'podium') {
    const top = Math.max(1, ...lines.map(l => l.votes))
    return (
      <div className="podium">
        {[...lines].sort((a, b) => b.votes - a.votes).map(line => (
          <div key={line.i} className={strong(line) ? 'col hi' : 'col'}>
            <div className="well"><b>{line.percent}%</b><div className="step" style={{ height: (line.votes / top) * 78 + '%' }} /></div>
            <span>{line.option}</span>
          </div>
        ))}
      </div>
    )
  }
  return (
    <div className="gbars">
      {lines.map(line => (
        <div className={strong(line) ? 'gb hi' : 'gb'} key={line.i}>
          <span className="gbt" dir="auto">{line.option}</span><b className="gbv">{line.percent}%</b>
          <div className="track" aria-hidden="true"><i style={{ width: line.percent + '%' }} /></div>
        </div>
      ))}
    </div>
  )
}

function Part({ item, results }: { item: Item; results: Results }) {
  const line = (n: unknown) => (typeof n === 'number' ? results.results[n - 1] : undefined)
  const text = str(item.text, 220)
  if (item.type === 'Headline') return <h2 className="headline">{text}</h2>
  if (item.type === 'Insight') return <p className="insight">{text}</p>
  if (item.type === 'Provocation') return <div className="provocation"><p className="k">Question for the room</p><p>{text}</p></div>
  if (item.type === 'Chart') return <Chart results={results} style={item.style} highlight={Number(item.highlight) || 0} />
  if (item.type === 'Spotlight') {
    const spot = line(item.option)
    if (spot) return (
      <div className="spot"><b>{spot.percent}%</b><div><p className="k">{spot.option}</p><p>{text}</p></div></div>
    )
  }
  if (item.type === 'Versus') {
    const a = line(item.first), b = line(item.second)
    if (a && b) return (
      <div className="versus">
        <div><b>{a.percent}%</b><span>{a.option}</span></div>
        <em>vs</em>
        <div><b>{b.percent}%</b><span>{b.option}</span></div>
        <p>{text}</p>
      </div>
    )
  }
  return <p className="note">[blocked component]</p>
}

/** Until the designed screen is ready the plain bars are shown, so numbers never wait for the AI. */
export function ResultView({ results, screen }: { results: Results; screen?: Designed | null }) {
  const ui = (screen?.pollId === results.pollId && screen.status === 'ready' ? screen.ui : null) as
    { mood?: unknown; components?: unknown } | null
  const items = Array.isArray(ui?.components) ? (ui.components as Item[]).slice(0, 5) : null
  return (
    <div className={'gen resultview ' + str(ui?.mood, 12)}>
      {items
        ? items.map((item, i) => <Part key={i} item={item ?? {}} results={results} />)
        : <Chart results={results} style="bars" highlight={0} />}
      <p className="note">{votes(results.total)}</p>
    </div>
  )
}

/** Each question, its leading answer and the figures come from the voting service; the AI adds the words. */
export function RecapView({ recap }: { recap: RecapData }) {
  const ui = (recap.screen?.status === 'ready' ? recap.screen.ui : null) as
    { headline?: unknown; closing?: unknown; lines?: unknown } | null
  const lines = Array.isArray(ui?.lines) ? (ui.lines as { vote?: unknown; text?: unknown }[]) : []
  if (recap.votes.length === 0) return <p className="note">No votes yet.</p>
  return (
    <div className="gen recapview">
      {ui?.headline != null && <h2 className="headline">{str(ui.headline, 90)}</h2>}
      {recap.votes.map((results, i) => {
        const top = Math.max(...results.results.map(l => l.votes))
        const leaders = results.results.filter(l => l.votes === top)
        const comment = str(lines.find(l => l?.vote === i + 1)?.text, 130)
        return (
          <div className="recapline" key={results.pollId}>
            <p className="k">{results.kicker} · {votes(results.total)}</p>
            <strong>{leaders.length > 1 ? 'Tie: ' : ''}{leaders.map(l => l.option).join(' / ')}</strong>
            <b>{leaders[0].percent}%{leaders.length > 1 ? ' each' : ''}</b>
            {comment && <p>{comment}</p>}
          </div>
        )
      })}
      {ui?.closing != null && <div className="provocation"><p>{str(ui.closing, 160)}</p></div>}
    </div>
  )
}

/** On the slides, whenever the AI is working: the companion thinking, and what it is doing. */
export function AiThinking({ label }: { label: string }) {
  return <p className="by waiting"><Loader label={label} /></p>
}
