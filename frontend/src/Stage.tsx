// The talk: a 1920×1080 deck scaled to the screen. Text slides come from deck/slides.html, which the server
// hands out for the speaker key only: without it this screen shows a lock. Vote and recap slides are live.
import { useCallback, useEffect, useLayoutEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { showCode, unlockScreen } from './access'
import { BrandLogo } from './BrandLogo'
import { StageSurface } from './a2ui/StageSurface'
import { api, type A2uiMessage, type Poll, type Snapshot } from './api'
import { AiThinking, Chart, DesignedBy, RecapView, ResultView, VoteView } from './Generated'
import { Companion } from './Companion'
import { CommandCenter } from './CommandCenter'
import { UnderTheSlide } from './UnderTheSlide'
import { BY_DOORS, SLIDES, useDeckLang, useSlides, type Slide } from './deck/slides'
import { showIn, translateScreen } from './i18n'
import { useDeck, type VotePhase } from './deck/useDeck'
import { useNotes } from './deck/useNotes'
import { joinUrl, joinUrlIsLocal, useJoinCode, useReportCode } from './joinCode'
import './deck/deck.css'

/** Shrinks what the AI wrote when it is too tall for the slide, so it never runs over the footer. */
function Fit({ children }: { children: ReactNode }) {
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const outer = box.current!, inner = outer.firstElementChild as HTMLElement
    let frame = 0
    const fit = () => {
      cancelAnimationFrame(frame)
      frame = requestAnimationFrame(() => {
        inner.style.zoom = '1'
        const room = outer.clientHeight, need = inner.offsetHeight
        if (room > 0 && need > room) inner.style.zoom = String(Math.max(0.6, room / need))
      })
    }
    // the screen arrives in pieces and is then translated: measure again at each change (not on our own style)
    const watch = new MutationObserver(fit)
    watch.observe(inner, { subtree: true, childList: true, characterData: true })
    fit()
    void document.fonts?.ready.then(fit)
    return () => { watch.disconnect(); cancelAnimationFrame(frame) }
  }, [])
  return <div className="fit" ref={box}><div className="fitin">{children}</div></div>
}

/** The slide shrinks to the left part of the screen when the panel beside it is open. */
function useScale(share: number) {
  const [, resized] = useState(0)
  useEffect(() => {
    const resize = () => resized(n => n + 1)
    window.addEventListener('resize', resize)
    return () => window.removeEventListener('resize', resize)
  }, [])
  return Math.min((window.innerWidth * share) / 1920, window.innerHeight / 1080)
}

function TextSlide({ slide, step }: { slide: Slide; step: number }) {
  const ref = useRef<HTMLElement>(null)
  useLayoutEffect(() => {
    ref.current?.querySelectorAll('[data-step]').forEach((e, i) => e.classList.toggle('on', i < step))
  })
  // a recorded demo is a step: it starts when its step is revealed and rewinds when the step is taken back.
  // Before any key or click on this screen, the browser only lets it play without sound.
  useEffect(() => {
    ref.current?.querySelectorAll('video').forEach(v => {
      if (!(v.closest('[data-step]')?.classList.contains('on') ?? true)) { v.pause(); v.currentTime = 0 }
      else if (v.paused && !v.currentTime) void v.play().catch(() => { v.muted = true; return v.play() }).catch(() => undefined)
    })
  }, [slide, step])
  // the slide's own words come already in the deck's language: the dictionary leaves them alone
  return <section ref={ref} className={slide.className} translate="no" dangerouslySetInnerHTML={slide.html}
    onClick={e => {
      // a click on a demo pauses or resumes it, or gives it its sound back if the browser started it muted
      // (the canvas does not take that click as "next")
      const v = (e.target as HTMLElement).closest('video')
      if (v?.muted) v.muted = false
      else if (v) void (v.paused ? v.play().catch(() => undefined) : v.pause())
    }} />
}

/** A text slide with the big code beside it, so a room can scan it while the speaker waits. */
function JoinSlide({ slide, step, qr, code }: { slide: Slide; step: number; qr: string; code?: string | null }) {
  return (
    <div className="joinslide">
      <TextSlide slide={slide} step={step} />
      <div className="joincode">
        {qr && <img src={qr} alt={'QR code to join: ' + joinUrl} />}
        <p>{joinUrl}</p>
        {code && <p className="c">code <b>{showCode(code)}</b></p>}
      </div>
    </div>
  )
}

/** "Ask the companion": the slide, with the companion itself beside it, as people meet it on their phones. */
function CompanionSlide({ slide, step }: { slide: Slide; step: number }) {
  return (
    <div className="companionwrap">
      <TextSlide slide={slide} step={step} />
      <Companion mood={step >= slide.steps ? 'happy' : step > 0 ? 'talking' : 'idle'} size={360} className="cp-spot" />
    </div>
  )
}

/** The open question: its words while the room answers, then the sorted answers once the speaker shows them. */
function OpenSlide({ slide, step, live, onMessages }: { slide: Slide; step: number; live: Snapshot | null; onMessages: OnMessages }) {
  const board = live?.stage?.find(c => c.kind === 'opinions')
  const op = live?.opinion
  if (board) {
    return (
      <section className="openboard">
        <p className="k">The room's answers</p>
        <h2>{slide.title}</h2>
        <StageSurface key={board.id} card={board} onMessages={onMessages} />
      </section>
    )
  }
  return (
    <div className="pickedwrap">
      <TextSlide slide={slide} step={step} />
      {live?.sorting ? <AiThinking label="The companion is reading your answers and sorting them…" /> : op && (
        <p className="opencount" role="status">
          {op.open ? <>Answering is open · <b>{op.count}</b> so far</> : op.count > 0 ? <><b>{op.count}</b> answers in</> : 'Answers open soon'}
        </p>
      )}
    </div>
  )
}

/** How the room used the companion tonight: its words until the speaker shows what the companion read in it. */
function UsageSlide({ slide, step, live, onMessages }: { slide: Slide; step: number; live: Snapshot | null; onMessages: OnMessages }) {
  const board = live?.stage?.find(c => c.kind === 'usage')
  if (board) {
    return (
      <section className="usageboard">
        <p className="k">Your companion, tonight</p>
        <StageSurface key={board.id} card={board} onMessages={onMessages} />
      </section>
    )
  }
  return (
    <div className="pickedwrap">
      <TextSlide slide={slide} step={step} />
      {live?.reading && <AiThinking label="The companion is reading how you used it tonight…" />}
    </div>
  )
}

/** "Someone will try this": the slide, and a live count of the attempts made on the companion tonight. */
function GuardSlide({ slide, step, live }: { slide: Slide; step: number; live: Snapshot | null }) {
  const g = live?.guard
  return (
    <div className="pickedwrap">
      <TextSlide slide={slide} step={step} />
      {g && (
        <div className="guardcount" role="status" aria-live="polite">
          <p className="k">Live, tonight</p>
          <div><b>{g.stopped}</b><span>stopped by the guard, unread by the model</span></div>
          <div><b>{g.passed}</b><span>got past the guard; code still said no</span></div>
          {/* one row per phone per round: a vote cannot be counted twice, whatever a message says */}
          <div className="zero"><b>0</b><span>votes counted twice</span></div>
        </div>
      )}
    </div>
  )
}

/** Several phones asked the companion about the same thing on this slide: the speaker sees it, so does the room. */
function SlideHint({ hint }: { hint: NonNullable<Snapshot['hint']> }) {
  return (
    <div className="slidehint" role="status">
      <Companion mood="talking" size={64} beat={hint.people} />
      <span>{hint.line}</span>
    </div>
  )
}

/**
 * The companion's bet on the vote, in the slide's empty top margin so it never takes room from the vote or its result:
 * sealed while the room votes, then revealed. The reveal first fills the screen for a few seconds, large, with the
 * lion's reason, then settles back into the margin. A click on it settles it at once.
 */
function LionBet({ bet }: { bet: NonNullable<Snapshot['lion']> }) {
  const revealed = bet.status === 'revealed'
  const [big, setBig] = useState(revealed)
  useEffect(() => {
    if (!revealed) return
    setBig(true)
    const settle = window.setTimeout(() => setBig(false), 7000)
    return () => window.clearTimeout(settle)
  }, [revealed, bet.pollId, bet.round])
  if (!revealed) {
    return (
      <div className="lionchip" role="status">
        <Companion mood={bet.status === 'thinking' ? 'thinking' : 'idle'} size={44} />
        <span>{bet.status === 'thinking' ? 'The companion is placing its bet…' : 'The companion has placed its bet. Sealed until the results.'}</span>
      </div>
    )
  }
  const verdict = bet.right == null ? '' : bet.right ? 'Right!' : 'Wrong this time.'
  const mood = bet.right ? 'happy' : bet.right === false ? 'stuck' : 'talking'
  const tone = bet.right ? ' right' : bet.right === false ? ' wrong' : ''
  return (
    <>
      <div className={'lionchip revealed' + tone} role="status">
        <Companion mood={mood} size={44} />
        <span>The companion bet on “{bet.option}”. <b>{verdict}</b></span>
      </div>
      {big && (
        <div className={'lionreveal' + tone} onClick={e => { e.stopPropagation(); setBig(false) }}>
          <Companion mood={mood} size={220} beat={1} />
          <p className="k">The companion’s bet</p>
          <p className="pick">“{bet.option}”</p>
          {verdict && <p className="verdict">{verdict}</p>}
          {bet.reason && <p className="why" dir="auto">“{bet.reason}”</p>}
        </div>
      )}
    </>
  )
}

/** The closing slide: only the questions the speaker chose appear under the title. */
function QuestionsSlide({ slide, step, picked }: { slide: Slide; step: number; picked: string[] }) {
  const report = useReportCode()
  return (
    <div className="pickedwrap">
      <TextSlide slide={slide} step={step} />
      {report && (
        <div className="reportqr"><img src={report} alt="QR code to download the report" /><span>Take it with you<small>The report, PDF</small></span></div>
      )}
      {picked.length > 0 && (
        <ul className="pickedq" aria-label="Questions from the room">
          {picked.slice(0, 4).map(text => <li key={text} dir="auto">{text}</li>)}
        </ul>
      )}
    </div>
  )
}

type OnMessages = (id: string, messages: A2uiMessage[]) => void

function VoteSlide({ poll, phase, live, qr, onMessages }: {
  poll: Poll; phase: VotePhase; live: Snapshot | null; qr: string; onMessages: OnMessages
}) {
  const results = live?.results?.pollId === poll.id ? live.results : null
  const bet = live?.lion?.pollId === poll.id && (phase === 'open' || phase === 'results') ? live.lion : null
  const surface = live?.stage?.find(c => c.kind === 'result')
  const tally = live?.stage?.find(c => c.kind === 'tally')
  const hidden = phase === 'away' || phase === 'ready'
  return (
    <section className={'vote ' + phase}>
      <p className="k">{poll.k}</p>
      {/* the question and its options stay off the screen until the speaker opens the vote */}
      <h2>{hidden ? 'The next vote is not open yet' : poll.q}</h2>
      {phase === 'results' && results ? (
        // drawn from A2UI messages; our own drawing is kept in case they are missing or refused
        <Fit>
          {surface ? (
            <StageSurface key={surface.id} card={surface} onMessages={onMessages}
              fallback={<ResultView results={results} screen={live?.resultScreen} />} />
          ) : (
            <>
              <ResultView results={results} screen={live?.resultScreen} />
              <DesignedBy screen={live?.resultScreen} what="Result screen" />
            </>
          )}
        </Fit>
      ) : (
        <div className="votebody">
          <Fit>
            {phase === 'open' && results ? (
              tally ? (
                <StageSurface key={tally.id} card={tally} onMessages={onMessages}
                  fallback={<Chart results={results} style="bars" highlight={0} />} />
              ) : <Chart results={results} style="bars" highlight={0} />
            ) : hidden ? <p className="count">Scan the code now. The choices appear here and on your phone when voting opens.</p>
              : <VoteView poll={poll} />}
          </Fit>
          <aside>
            <div className="joinqr">{qr && <img src={qr} alt={'QR code for ' + joinUrl} />}</div>
            <p>{phase === 'open' ? 'Vote on your phone' : 'Scan to join'}</p>
            <small>{joinUrl}{live?.door?.code && <><br />code <b>{showCode(live.door.code)}</b></>}</small>
          </aside>
        </div>
      )}
      {bet && <LionBet bet={bet} />}
    </section>
  )
}

function RecapSlide({ slide, live, onMessages }: { slide: Slide; live: Snapshot | null; onMessages: OnMessages }) {
  const surface = live?.stage?.find(c => c.kind === 'recap')
  return (
    <section className="recap">
      <div className="head" dangerouslySetInnerHTML={slide.html} />
      <div className="recapbody">
        <ul className="said">{SLIDES.filter(s => s.recap).map(s => <li key={s.recap}>{s.recap}</li>)}</ul>
        <Fit>
          {!live?.recap ? <p className="mute">Your votes appear here when the speaker opens this slide.</p>
            : surface ? (
              <StageSurface key={surface.id} card={surface} onMessages={onMessages}
                fallback={<RecapView recap={live.recap} />} />
            ) : <><RecapView recap={live.recap} /><DesignedBy screen={live.recap.screen} what="Recap" /></>}
        </Fit>
      </div>
    </section>
  )
}

/** Nothing of the talk shows until the speaker opens it with the key. */
export function Stage({ polls, live }: { polls: Poll[]; live: Snapshot | null }) {
  const [key, setKey] = useState(() => sessionStorage.getItem('speakerKey') ?? '')
  const [draft, setDraft] = useState('')
  // the doors and the slides go together: opening the doors opens the slides on the speaker's own browser (the one
  // that unlocked the console), closing them locks the slides again, even on a screen opened with the key
  const doorsOpen = live?.door ? live.door.open : null
  const before = useRef(doorsOpen)
  useEffect(() => {
    if (before.current === true && doorsOpen === false) {
      sessionStorage.removeItem('speakerKey')
      setKey('')
    }
    before.current = doorsOpen
  }, [doorsOpen])
  const slides = useSlides(key || (doorsOpen && live?.door?.locked ? BY_DOORS : ''))
  useEffect(() => {
    if (slides !== 'ready' || !key) return
    sessionStorage.setItem('speakerKey', key)
    void unlockScreen(key).catch(() => undefined)
  }, [slides, key])
  if (slides === 'ready') return <Deck key={key ? 'key' : 'doors'} polls={polls} live={live} speakerKey={key || BY_DOORS} />
  const open = (e: FormEvent) => { e.preventDefault(); setKey(draft.trim()); setDraft('') }
  return (
    <div className="slidelock">
      <BrandLogo className="large" />
      <p className="k">DemoConf</p>
      <h1>The slides are locked</h1>
      <p>They open with the doors, on the browser where you unlocked the speaker console. Or type the key.</p>
      {slides === 'loading' ? <p>Opening the slides…</p> : (
        <form onSubmit={open}>
          <input type="password" autoFocus value={draft} onChange={e => setDraft(e.target.value)} placeholder="Speaker key" aria-label="Speaker key" autoComplete="off" />
          <button type="submit">Open the slides</button>
        </form>
      )}
      {typeof slides === 'object' && key && <p className="problem">{slides.error}</p>}
    </div>
  )
}

function Deck({ polls, live, speakerKey }: { polls: Poll[]; live: Snapshot | null; speakerKey: string }) {
  const [key, setKey] = useState(speakerKey)
  const [draft, setDraft] = useState('')
  const [asking, setAsking] = useState(false)
  const [keyError, setKeyError] = useState('')
  const door = live?.door
  const qr = useJoinCode(door?.code)
  const speakerNotes = useNotes(key)
  const [dark, setDark] = useState(false)
  const [notes, setNotes] = useState(false)
  const [overview, setOverview] = useState(false)
  const [under, setUnder] = useState(false)
  const [received, setReceived] = useState<Record<string, A2uiMessage[]>>({})
  const onMessages = useCallback<OnMessages>((id, messages) =>
    setReceived(all => (all[id] === messages ? all : { ...all, [id]: messages })), [])
  const [timerStart, setTimerStart] = useState<number | null>(null)
  const [now, setNow] = useState(0)
  const scale = useScale(under ? 0.62 : 1)
  const deck = useDeck(live, key)
  const [lang, toggleLang] = useDeckLang()
  // the recorded demos are fetched as the deck opens, so a slow network in the room cannot stall them on stage
  useEffect(() => {
    const clips = new Set(SLIDES.flatMap(s => [...s.html.__html.matchAll(/<video[^>]*\ssrc="([^"]+)"/g)].map(m => m[1])))
    clips.forEach(src => void fetch(src).then(r => r.blob()).catch(() => undefined))
  }, [])
  // everything the app draws around the slides (votes, recap, join code) follows the deck's language
  const screen = useRef<HTMLDivElement>(null)
  useEffect(() => showIn(lang), [lang])
  useEffect(() => (screen.current ? translateScreen(screen.current) : undefined), [])
  const { current, slide, step, phase } = deck
  const poll = polls.find(p => p.id === current.pollId)
  const asked = live?.stage?.find(c => c.kind === 'asked')
  // the surface visible right now, if this screen is drawn with A2UI at all
  const showing = current.type === 'recap' ? 'recap'
    : live?.results?.pollId !== poll?.id ? undefined : phase === 'results' ? 'result' : phase === 'open' ? 'tally' : undefined
  const drawn = asked ?? live?.stage?.find(c => c.kind === showing)

  useEffect(() => {
    if (timerStart === null) return
    const tick = window.setInterval(() => setNow(Date.now()), 500)
    return () => window.clearInterval(tick)
  }, [timerStart])

  useEffect(() => {
    const press = (e: KeyboardEvent) => {
      if (e.metaKey || e.ctrlKey || e.altKey || e.target instanceof HTMLInputElement) return
      if (e.key === ' ' && e.target instanceof HTMLButtonElement) return // space already presses the button
      const letter = e.key.toLowerCase()
      const ahead = ['ArrowRight', ' ', 'PageDown'].includes(e.key)
      if (ahead || ['ArrowLeft', 'PageUp'].includes(e.key)) {
        e.preventDefault()
        if (e.repeat) return
        // shift skips a whole slide, whatever the vote is doing
        if (e.shiftKey) deck.goTo(slide + (ahead ? 1 : -1))
        else if (ahead) deck.forward()
        else deck.back()
      } else if (e.key === 'Home') deck.goTo(0)
      else if (letter === 'j') deck.toggleJoin()
      else if (letter === 'l') toggleLang()
      else if (e.key === 'End') deck.goTo(SLIDES.length - 1)
      else if (e.key === 'Escape') { setOverview(false); setAsking(false); setUnder(false); if (deck.joinShown) deck.toggleJoin() }
      else if (letter === 'u') setUnder(v => !v)
      else if (letter === 'o') setOverview(v => !v)
      else if (letter === 's') setNotes(v => !v)
      else if (letter === 'd') setDark(v => !v)
      else if (letter === 't') { setNow(Date.now()); setTimerStart(v => (v === null ? Date.now() : null)) }
      else if (letter === 'f') void (document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen())
      else if (letter === 'r') deck.reset()
    }
    window.addEventListener('keydown', press)
    return () => window.removeEventListener('keydown', press)
  }, [deck, slide, toggleLang])

  const unlock = async (e: FormEvent) => {
    e.preventDefault()
    // a harmless authenticated read checks the key before it is kept
    try {
      await api('/speaker/questions', undefined, { 'X-Speaker-Key': draft })
      await unlockScreen(draft)
      sessionStorage.setItem('speakerKey', draft)
      setKey(draft); setDraft(''); setAsking(false); setKeyError('')
    } catch (err) {
      setKeyError((err as Error).message)
    }
  }

  const seconds = timerStart === null ? null : Math.max(0, Math.floor((now - timerStart) / 1000))
  const swipe = useRef(0)

  return (
    <div className="deck" ref={screen} lang={lang} data-theme={dark ? 'dark' : 'light'}
      onTouchStart={e => { swipe.current = e.touches[0].clientX }}
      onTouchEnd={e => {
        const moved = e.changedTouches[0].clientX - swipe.current
        if (Math.abs(moved) > 50) (moved < 0 ? deck.forward : deck.back)()
      }}>
      <div className="canvas" style={{ left: under ? '31%' : '50%', transform: `translate(-50%,-50%) scale(${scale})` }}
        onClick={e => {
          // a click advances text slides; votes are only driven by keys and buttons
          if (!current.pollId && !(e.target as HTMLElement).closest('button,a,input,video')) deck.forward()
        }}>
        <div className="progress" style={{ width: ((slide + 1) / SLIDES.length) * 100 + '%' }} />
        {seconds !== null && <div className="timer">{Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, '0')}</div>}
        {asked ? (
          <section className="asked"><StageSurface key={asked.id} card={asked} onMessages={onMessages} /></section>
        ) : current.type === 'vote' && poll ? <VoteSlide key={slide} poll={poll} phase={phase!} live={live} qr={qr} onMessages={onMessages} />
          : current.type === 'join' ? <JoinSlide key={slide} slide={current} step={step} qr={qr} code={door?.code} />
          : current.type === 'open' ? <OpenSlide key={slide} slide={current} step={step} live={live} onMessages={onMessages} />
          : current.type === 'usage' ? <UsageSlide key={slide} slide={current} step={step} live={live} onMessages={onMessages} />
          : current.type === 'command' ? <CommandCenter key={slide} run={live?.command} speakerKey={key} />
          : current.type === 'guard' ? <GuardSlide key={slide} slide={current} step={step} live={live} />
          : current.type === 'questions' ? <QuestionsSlide key={slide} slide={current} step={step} picked={live?.picked ?? []} />
          : current.type === 'recap' ? <RecapSlide key={slide} slide={current} live={live} onMessages={onMessages} />
          : current.className.includes('companionslide') ? <CompanionSlide key={slide} slide={current} step={step} />
          : <TextSlide key={slide} slide={current} step={step} />}
        {live?.hint && live.hint.slide === slide && !asked && <SlideHint hint={live.hint} />}
        <footer className={'foot ' + (asked ? '' : current.className)}><span className="footbrand"><BrandLogo /><img className="aemlogo" src="/event.png" alt="DemoConf" width={640} height={234} /><img className="guestlogo" src="/guest-logo.svg" alt="Guest" width={64} height={64} /></span><span>{slide + 1} / {SLIDES.length}</span></footer>
        {/* a small code stays in the margin for latecomers; vote slides already show a large one */}
        {qr && !(current.type === 'vote' && !asked) && current.type !== 'join' && !deck.joinShown && (
          <div className="cornerjoin"><img src={qr} alt={'QR code to join: ' + joinUrl} /><span>Join live</span></div>
        )}
        {deck.joinShown && (
          <div className="bigjoin" role="dialog" aria-label="Scan to join">
            <BrandLogo className="large" />
            <p className="h">Just arrived? Scan to join</p>
            {qr && <img src={qr} alt={'QR code to join: ' + joinUrl} />}
            <p className="u">{joinUrl}{door?.code && <> · code {showCode(door.code)}</>}</p>
            {door?.locked && !door.open && <p className="warn">The doors are closed. Open them from the remote.</p>}
            <p className="s">Opens in your browser, nothing to install. Tap “Catch me up” to see what you missed.</p>
            {joinUrlIsLocal && <p className="warn">This address only works on this computer. Phones need the hosted address.</p>}
          </div>
        )}
        {notes && <div className="notes">{!key ? 'Unlock the speaker controls to see the notes.'
          : speakerNotes?.[slide] ?? (speakerNotes ? 'No notes for this slide.' : 'Loading the notes…')}</div>}
      </div>

      <div className={'controls' + (asking || deck.error || keyError ? ' show' : '')}>
        {(deck.error || keyError) && <span className="problem">{deck.error || keyError}</span>}
        {door?.locked && !door.open && <span className="problem">Doors closed: phones cannot get in.</span>}
        {asking ? (
          <form onSubmit={unlock}>
            <input type="password" autoFocus value={draft} onChange={e => setDraft(e.target.value)} placeholder="Speaker key" aria-label="Speaker key" autoComplete="off" />
            <button type="submit">Unlock</button>
          </form>
        ) : (
          <>
            <button onClick={e => { e.currentTarget.blur(); deck.back() }} aria-label="Back">◀</button>
            <button onClick={e => { e.currentTarget.blur(); deck.forward() }}>{deck.nextLabel} ▶</button>
            <button onClick={e => { e.currentTarget.blur(); deck.toggleJoin() }} aria-pressed={deck.joinShown}>Join code (J)</button>
            <button onClick={e => { e.currentTarget.blur(); setUnder(v => !v) }} aria-pressed={under}>Under the slide (U)</button>
            <button onClick={e => { e.currentTarget.blur(); toggleLang() }}>{lang === 'fr' ? 'English' : 'Français'} (L)</button>
            {!key && <button onClick={() => setAsking(true)}>Speaker controls</button>}
          </>
        )}
      </div>

      {deck.apart && !asking && !deck.joinShown && (
        <div className="unsynced" role="status">
          <span><b>Phones are not following this screen.</b> {deck.phonesAt ? `They show slide ${deck.phonesAt}.` : 'They show no slide yet.'}</span>
          <button onClick={e => { e.currentTarget.blur(); setAsking(true) }}>Enter speaker key</button>
        </div>
      )}

      {under && <UnderTheSlide surface={drawn?.id} messages={drawn ? received[drawn.id] : undefined} onClose={() => setUnder(false)} />}

      {overview && (
        <div className="overview">
          {SLIDES.map((s, i) => (
            <button key={i} className={i === slide ? 'on' : ''} onClick={() => { setOverview(false); deck.goTo(i) }}>
              {i + 1}. {polls.find(p => p.id === s.pollId)?.k ?? s.title}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
