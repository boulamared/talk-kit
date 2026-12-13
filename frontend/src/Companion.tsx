// The companion: the Acme lion, at the top of the chat and on the slides. Each mood is one of the companion's own
// animations (thinking, talking, celebrating) or a still frame of it, moved a little by CSS (floating, leaning in,
// a jolt when shocked, a shake of the head when stuck). The pictures are loaded when the app opens, so changing
// mood never waits for a download.
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import './companion.css'
import { LANGS, langChosen, setLang, useLang } from './i18n'
import { Loader } from './Loading'

export type Mood = 'idle' | 'listening' | 'thinking' | 'talking' | 'happy' | 'hello' | 'shocked' | 'stuck' | 'angry' | 'hungry' | 'sleepy'

/** The picture each mood shows. Listening uses the resting lion, leaning in. */
const PICTURE: Record<Mood, string> = {
  idle: '/lion/idle.png',
  listening: '/lion/idle.png',
  thinking: '/lion/thinking.webp',
  talking: '/lion/talking.webp',
  happy: '/lion/happy.webp',
  // no salute of its own yet: the cheerful lion, waving a paw drawn over it
  hello: '/lion/happy.webp',
  shocked: '/lion/shocked.png',
  stuck: '/lion/stuck.png',
  angry: '/lion/angry.webp',
  hungry: '/lion/hungry.webp',
  // falls asleep once and stays asleep
  sleepy: '/lion/sleepy.webp',
}
/**
 * How long each reaction plays, once, before the companion rests again (the animation's own length). The moods that are
 * not listed (thinking, talking, listening, idle, sleepy) last as long as what they show.
 */
export const REACTION_MS: Partial<Record<Mood, number>> = { happy: 1950, hello: 1950, angry: 1950, hungry: 2250, stuck: 1800, shocked: 1800 }

// fetched soon after the app opens, so a new mood shows at once without slowing the first screen. The browser shares
// one animation among all images with the same address, so a reaction played once would not play again: each
// showing gets its own address for the same downloaded file, and starts from its first frame.
const files = new Map<string, Blob>()
const warm = () => {
  for (const src of new Set(Object.values(PICTURE)))
    void fetch(src).then(r => (r.ok ? r.blob() : null)).then(b => { if (b) files.set(src, b) }).catch(() => undefined)
}
if (typeof window !== 'undefined') setTimeout(warm, 1500)

function useFresh(src: string, beat = 0) {
  // eslint-disable-next-line react-hooks/exhaustive-deps -- a new beat is the same picture, played again
  const url = useMemo(() => { const file = files.get(src); return file ? URL.createObjectURL(file) : src }, [src, beat])
  useEffect(() => () => { if (url.startsWith('blob:')) setTimeout(() => URL.revokeObjectURL(url), 1000) }, [url])
  return url
}

/** beat: a new number plays the same mood again from its start (the same reaction to a new result). */
export function Companion({ mood = 'idle', size = 56, className = '', beat }: { mood?: Mood; size?: number; className?: string; beat?: number }) {
  const src = useFresh(PICTURE[mood], beat)
  // the picture it leaves fades out under the new one, so a change of mood is a turn of the head, not a cut
  const [gone, setGone] = useState<string | null>(null)
  const shown = useRef(src)
  useEffect(() => {
    if (shown.current === src) return
    setGone(shown.current)
    shown.current = src
    const clear = setTimeout(() => setGone(null), 260)
    return () => clearTimeout(clear)
  }, [src])
  return (
    <span className={('companion ' + className).trim()} data-mood={mood} aria-hidden="true"
      style={{ width: size, height: size, ['--cp-size' as string]: size + 'px' }}>
      <span className="cp-shadow" />
      <span className="cp-body">
        {/* a new element for each showing, so its animation starts from the first frame instead of half-way through */}
        {gone && <img key={'out' + gone} className="cp-out" src={gone} alt="" draggable={false} />}
        <img key={src} src={src} alt="" draggable={false} />
      </span>
      <span className="cp-extra cp-bang">!</span>
      <span className="cp-extra cp-drop" />
      <span className="cp-extra cp-paw">👋</span>
    </span>
  )
}

/**
 * The companion signing what it made for the slides and the phones, like a third speaker: thinking while it works,
 * one happy hop when its work arrives, then resting beside the line that credits it.
 */
export function CompanionNote({ text, size = 36 }: { text: string; size?: number }) {
  const busy = text.trimEnd().endsWith('…')
  const made = !busy && !/no AI design/i.test(text)
  const [mood, setMood] = useState<Mood>(busy ? 'thinking' : made ? 'happy' : 'idle')
  useEffect(() => {
    if (busy) { setMood('thinking'); return }
    if (!made) { setMood('idle'); return }
    setMood('happy')
    const rest = setTimeout(() => setMood('idle'), REACTION_MS.happy)
    return () => clearTimeout(rest)
  }, [busy, made])
  if (busy) return <Loader label={text} />
  return (
    <span className="cp-note">
      <Companion mood={mood} size={size} />
      <span dir="auto">{text}</span>
    </span>
  )
}

const HELLO_KEY = 'aem-lion-hello'
/** Whether this phone has not met the companion yet. */
export const firstVisit = () => { try { return !localStorage.getItem(HELLO_KEY) } catch { return false } }

/**
 * The first time someone opens the app: the companion appears big in the middle, says hi, then flies up to its place at
 * the top of the chat (target). A tap skips ahead. Played once per phone.
 */
export function LionHello({ target, onDone }: { target: () => HTMLElement | null; onDone: () => void }) {
  const box = useRef<HTMLDivElement>(null)
  const [phase, setPhase] = useState<'hello' | 'fly'>('hello')
  const [move, setMove] = useState<string>('')
  const finished = useRef(false)
  const [lang] = useLang()
  // a phone that has not picked a language yet gets time to pick one
  const [choosing] = useState(() => !langChosen())

  const finish = useCallback(() => {
    if (finished.current) return
    finished.current = true
    try { localStorage.setItem(HELLO_KEY, '1') } catch { /* private browsing: it may say hi again */ }
    onDone()
  }, [onDone])

  const fly = useCallback(() => {
    if (phase === 'fly') return
    const from = box.current?.querySelector('.companion')?.getBoundingClientRect()
    const to = target()?.getBoundingClientRect()
    if (!from || !to || matchMedia('(prefers-reduced-motion: reduce)').matches) return finish()
    const dx = to.left + to.width / 2 - (from.left + from.width / 2)
    const dy = to.top + to.height / 2 - (from.top + from.height / 2)
    setMove(`translate(${dx}px, ${dy}px) scale(${to.width / from.width})`)
    setPhase('fly')
    setTimeout(finish, 800)
  }, [phase, target, finish])

  useEffect(() => {
    const wait = setTimeout(fly, choosing ? 8000 : 2300)
    return () => clearTimeout(wait)
  }, [fly, choosing])

  return (
    <div className={'lionhello ' + phase} ref={box} onClick={fly} role="status">
      <div className="lh-lion" style={move ? { transform: move } : undefined}>
        <Companion mood="happy" size={190} />
      </div>
      <p className="lh-hi">Hi! I’m your talk companion.</p>
      {choosing && (
        <div className="lh-langs" role="group" aria-label="Choose your language" translate="no">
          {LANGS.map(l => (
            <button key={l.code} type="button" className={l.code === lang ? 'on' : ''} lang={l.code}
              onClick={e => { e.stopPropagation(); setLang(l.code); try { localStorage.setItem('aem-lang', l.code) } catch { /* private */ } fly() }}>
              {l.name}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
