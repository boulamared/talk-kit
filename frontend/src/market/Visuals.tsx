// What each market tool draws. The numbers and words come from tools.ts, already worked out and translated; this
// file only shows them. Motion is decoration: with reduced motion everything appears in its final state.
import { useEffect, useRef, useState } from 'react'
import { ArrowDown, Check, User, X } from 'lucide-react'
import { t } from '../i18n'
import type { Art } from './tools'

const PIPS: Record<number, [number, number][]> = {
  1: [[50, 50]], 2: [[28, 28], [72, 72]], 3: [[28, 28], [50, 50], [72, 72]], 4: [[28, 28], [72, 28], [28, 72], [72, 72]],
  5: [[28, 28], [72, 28], [50, 50], [28, 72], [72, 72]], 6: [[28, 26], [72, 26], [28, 50], [72, 50], [28, 74], [72, 74]],
}

function Dice({ faces, rolls, total }: { faces: 6 | 20; rolls: number[]; total?: string }) {
  return (
    <>
      <div className="v-dice" role="img" aria-label={`d${faces}: ${rolls.join(', ')}`}>
        {rolls.map((n, i) => (
          <svg key={i} viewBox="0 0 100 100" className="v-die" style={{ animationDelay: `${i * 90}ms` }} aria-hidden="true">
            {faces === 6 ? <>
              <rect x="6" y="6" width="88" height="88" rx="20" className="v-face" />
              {PIPS[n].map(([x, y]) => <circle key={`${x}-${y}`} cx={x} cy={y} r="8.5" className="v-pip" />)}
            </> : <>
              <polygon points="50,3 93,27 93,73 50,97 7,73 7,27" className="v-face" />
              <path d="M50 20 L78 68 L22 68 Z M50 3 V20 M93 27 L50 20 L7 27 M93 73 L78 68 L50 97 L22 68 L7 73 M93 27 L78 68 M7 27 L22 68" className="v-edge" />
              <text x="50" y="58" textAnchor="middle" className="v-num">{n}</text>
            </>}
          </svg>
        ))}
      </div>
      {total && <div className="v-pill">Total <b>{total}</b></div>}
    </>
  )
}

function Coin({ heads, label }: { heads: boolean; label: string }) {
  return (
    <div className="v-coinbox">
      <div className="v-coin" role="img" aria-label={label}><span>{heads ? '★' : '1'}</span></div>
      <div className="v-pill"><b>{label}</b></div>
    </div>
  )
}

const SLICES = ['#E84137', '#2E7D8C', '#E9A23B', '#5B6ABF', '#3C9D6B', '#B4508C']
const at = (deg: number, r: number) => [100 + r * Math.sin(deg * Math.PI / 180), 100 - r * Math.cos(deg * Math.PI / 180)]

function Wheel({ names, winner }: { names: string[]; winner: number }) {
  const slice = 360 / names.length
  // several whole turns, ending with the winner's slice under the pointer
  const end = 360 * 5 - (winner + 0.5) * slice
  const [turn, setTurn] = useState(0)
  const [done, setDone] = useState(false)
  useEffect(() => {
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches
    const start = setTimeout(() => setTurn(end), 60)
    const stop = setTimeout(() => setDone(true), still ? 80 : 3300)
    return () => { clearTimeout(start); clearTimeout(stop) }
  }, [end])
  return (
    <div className="v-wheelbox">
      <div className="v-wheel">
        <i className="v-pointer" aria-hidden="true" />
        <svg viewBox="0 0 200 200" style={{ transform: `rotate(${turn}deg)` }} aria-hidden="true">
          {names.map((name, i) => {
            const [x1, y1] = at(i * slice, 96), [x2, y2] = at((i + 1) * slice, 96), mid = (i + 0.5) * slice
            // two names make two half discs; the last slice never takes the first one's colour
            const colour = SLICES[(i === names.length - 1 && i % SLICES.length === 0 ? 1 : i) % SLICES.length]
            return (
              <g key={name}>
                <path d={`M100 100 L${x1} ${y1} A96 96 0 ${slice > 180 ? 1 : 0} 1 ${x2} ${y2} Z`} fill={colour} stroke="#fff" strokeWidth="1.5" />
                <text x="164" y="100" transform={`rotate(${mid - 90} 100 100)`} textAnchor="middle" dominantBaseline="central"
                  fontSize={names.length > 10 ? 8 : 11}>{name.length > 9 ? name.slice(0, 8) + '…' : name}</text>
              </g>
            )
          })}
          <circle cx="100" cy="100" r="16" className="v-hub" />
        </svg>
      </div>
      <div className={'v-winner' + (done ? ' on' : '')} aria-live="polite" dir="auto">{done ? names[winner] : '…'}</div>
    </div>
  )
}

const clock = (n: number) => `${String(Math.floor(n / 60)).padStart(2, '0')}:${String(n % 60).padStart(2, '0')}`

function Countdown({ seconds }: { seconds: number }) {
  const [left, setLeft] = useState(seconds)
  const [running, setRunning] = useState(false)
  const done = useRef(false)
  useEffect(() => {
    if (!running) return
    const timer = setInterval(() => setLeft(n => Math.max(n - 1, 0)), 1000)
    return () => clearInterval(timer)
  }, [running])
  useEffect(() => { if (left === 0 && running && !done.current) { done.current = true; setRunning(false) } }, [left, running])
  const round = 2 * Math.PI * 52
  return (
    <div className="v-timer">
      <div className={'v-ring' + (left === 0 ? ' over' : '')}>
        <svg viewBox="0 0 120 120" aria-hidden="true">
          <circle cx="60" cy="60" r="52" className="track" />
          <circle cx="60" cy="60" r="52" className="left" strokeDasharray={round} strokeDashoffset={round * (1 - left / seconds)} />
        </svg>
        <b aria-live="off">{clock(left)}</b>
      </div>
      <div className="v-row">
        <button type="button" className="p" disabled={left === 0} onClick={() => setRunning(r => !r)}>{left === 0 ? t('Done!') : running ? t('Pause') : left === seconds ? t('Start') : t('Resume')}</button>
        <button type="button" className="chip" onClick={() => { setRunning(false); setLeft(seconds); done.current = false }}>{t('Reset')}</button>
      </div>
    </div>
  )
}

function PokerCard({ value }: { value: string }) {
  return (
    <div className="v-card" role="img" aria-label={value}>
      <span>{value}</span>
      <b>{value}</b>
      <span>{value}</span>
    </div>
  )
}

function Split({ people, each, parts, tipShare }: Extract<Art, { kind: 'split' }>) {
  return (
    <div className="v-split">
      <div className="v-people">
        {Array.from({ length: Math.min(people, 12) }, (_, i) => (
          <div className="v-person" key={i} style={{ animationDelay: `${i * 60}ms` }}>
            <span><User size={20} strokeWidth={2} aria-hidden="true" /></span>
            <b>{each}</b>
          </div>
        ))}
        {people > 12 && <div className="v-person more"><span>+{people - 12}</span><b>{each}</b></div>}
      </div>
      <div className="v-bar" aria-hidden="true"><i style={{ width: `${(1 - tipShare) * 100}%` }} /><i className="tip" style={{ width: `${tipShare * 100}%` }} /></div>
      <div className="v-legend">{parts.map(([label, value], i) => <span key={label} className={'k' + i}>{label} <b>{value}</b></span>)}</div>
    </div>
  )
}

function Money({ code, amount }: { code: string; amount: string }) {
  return <div className="v-note"><i aria-hidden="true">{code}</i><b>{amount}</b><span>{code}</span></div>
}

function Exchange({ from, to, rate }: Extract<Art, { kind: 'exchange' }>) {
  return (
    <div className="v-swap">
      <Money code={from[1]} amount={from[0]} />
      <div className="v-rate"><ArrowDown size={20} strokeWidth={2.2} aria-hidden="true" /><span>{rate}</span></div>
      <Money code={to[1]} amount={to[0]} />
    </div>
  )
}

function Measure({ category, from, to, level }: Extract<Art, { kind: 'measure' }>) {
  return (
    <div className="v-measure">
      {category === 'temp' ? (
        <svg viewBox="0 0 40 120" className="v-thermo" aria-hidden="true">
          <rect x="13" y="6" width="14" height="88" rx="7" className="glass" />
          <rect x="17" y={90 - 80 * level} width="6" height={80 * level + 8} rx="3" className="fill" />
          <circle cx="20" cy="101" r="14" className="fill" />
        </svg>
      ) : category === 'volume' ? (
        <svg viewBox="0 0 70 90" className="v-jug" aria-hidden="true">
          <rect x="8" y="30" width="54" height="52" className="fill" />
          <path d="M8 8 H62 V76 Q62 84 54 84 H16 Q8 84 8 76 Z" className="glass" />
          <path d="M44 30 H62 M50 44 H62 M44 58 H62 M50 72 H62" className="marks" />
        </svg>
      ) : category === 'mass' ? (
        <svg viewBox="0 0 90 80" className="v-scale" aria-hidden="true">
          <path d="M45 12 V70 M18 70 H72 M12 22 H78" className="beam" />
          <path d="M12 22 L2 46 H22 Z M78 22 L68 46 H88 Z" className="pan" />
        </svg>
      ) : (
        <svg viewBox="0 0 200 36" className="v-ruler" aria-hidden="true">
          <rect x="1" y="1" width="198" height="34" rx="5" />
          {Array.from({ length: 19 }, (_, i) => <path key={i} d={`M${(i + 1) * 10} 1 v${i % 2 ? 16 : 9}`} />)}
        </svg>
      )}
      <div className="v-conv">
        <span>{from}</span>
        <ArrowDown size={18} strokeWidth={2.2} aria-hidden="true" />
        <b>{to}</b>
      </div>
    </div>
  )
}

function Reels({ words, pools }: Extract<Art, { kind: 'reels' }>) {
  return (
    <div className="v-reels" role="img" aria-label={words.join(' ')}>
      {words.map((word, i) => {
        const strip = [...pools[i], ...pools[i], word]
        return (
          <div className="v-reel" key={i} aria-hidden="true">
            <div style={{ '--n': strip.length - 1, animationDuration: `${1.1 + i * 0.5}s` } as React.CSSProperties}>
              {strip.map((w, k) => <span key={k}>{w}</span>)}
            </div>
          </div>
        )
      })}
    </div>
  )
}

function Clocks({ clocks }: Extract<Art, { kind: 'clocks' }>) {
  return (
    <div className="v-clocks">
      {clocks.map(c => {
        const night = c.hour < 7 || c.hour >= 19
        const hand = (deg: number, length: number) => { const r = deg * Math.PI / 180; return { x2: 30 + length * Math.sin(r), y2: 30 - length * Math.cos(r) } }
        return (
          <div key={c.city} className="v-clock">
            <svg viewBox="0 0 60 60" className={night ? 'night' : 'day'} aria-hidden="true">
              <circle cx="30" cy="30" r="28" />
              {Array.from({ length: 12 }, (_, i) => <path key={i} d="M30 5 v4" transform={`rotate(${i * 30} 30 30)`} />)}
              <line x1="30" y1="30" {...hand((c.hour % 12) * 30 + c.minute / 2, 13)} className="h" />
              <line x1="30" y1="30" {...hand(c.minute * 6, 20)} className="m" />
            </svg>
            <b>{c.time}</b>
            <span>{night ? '☾' : '☀'} {c.city}</span>
          </div>
        )
      })}
    </div>
  )
}

function Contrast({ fg, bg, ratio, checks }: Extract<Art, { kind: 'contrast' }>) {
  // the scale runs from 1 to 21; a log scale gives the thresholds room
  const place = (v: number) => (Math.log(v) / Math.log(21)) * 100
  return (
    <div className="v-contrast">
      <div className="v-preview" style={{ background: bg, color: fg }} dir="ltr">
        <b>Aa</b>
        <span>The quick brown fox jumps over the lazy dog.</span>
        <i style={{ background: fg, color: bg }}>Button</i>
      </div>
      <div className="v-ratio"><b>{ratio.toFixed(2)}</b> : 1</div>
      <div className="v-meter" aria-hidden="true">
        {[3, 4.5, 7].map(v => <u key={v} style={{ left: `${place(v)}%` }}><small>{v}</small></u>)}
        <i style={{ left: `${place(ratio)}%` }} />
      </div>
      <div className="v-checks">
        {checks.map(([label, pass]) => (
          <span key={label} className={pass ? 'pass' : 'fail'}>
            {pass ? <Check size={14} strokeWidth={3} aria-label="pass" /> : <X size={14} strokeWidth={3} aria-label="fail" />}{label}
          </span>
        ))}
      </div>
    </div>
  )
}

export function Visual({ art }: { art: Art }) {
  switch (art.kind) {
    case 'dice': return <Dice faces={art.faces} rolls={art.rolls} total={art.total} />
    case 'coin': return <Coin heads={art.heads} label={art.label} />
    case 'wheel': return <Wheel names={art.names} winner={art.winner} />
    case 'timer': return <Countdown seconds={art.seconds} />
    case 'card': return <PokerCard value={art.value} />
    case 'split': return <Split {...art} />
    case 'exchange': return <Exchange {...art} />
    case 'measure': return <Measure {...art} />
    case 'reels': return <Reels {...art} />
    case 'clocks': return <Clocks {...art} />
    case 'contrast': return <Contrast {...art} />
  }
}
