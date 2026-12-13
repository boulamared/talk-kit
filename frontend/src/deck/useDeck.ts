// One set of rules for moving through the talk, shared by the big screen and the speaker's remote.
// The slide moves locally first, so the talk goes on even if the server cannot be reached.
import { useCallback, useEffect, useRef, useState } from 'react'
import { api, type Snapshot } from '../api'
import { BY_DOORS, SLIDES } from './slides'

export type VotePhase = 'away' | 'ready' | 'open' | 'results'

export function votePhase(live: Snapshot | null, pollId: string): VotePhase {
  if (live?.state.pollId !== pollId) return 'away'
  if (live.state.open) return 'open'
  // results only for a vote that has been opened: saved rehearsal votes stay hidden until then
  return live.state.opened && live.results?.pollId === pollId && live.results.total > 0 ? 'results' : 'ready'
}

const clamp = (n: number) => Math.max(0, Math.min(SLIDES.length - 1, n))

export function useDeck(live: Snapshot | null, key: string) {
  const [me] = useState(() => Math.random().toString(36).slice(2, 12))
  const [position, setPosition] = useState(() => ({ slide: clamp(live?.deck?.slide ?? 0), step: live?.deck?.step ?? 0 }))
  const [error, setError] = useState('')
  const latest = useRef(live)
  latest.current = live
  const queue = useRef(Promise.resolve())

  // follow moves made by another screen (or the server's position after a reload), never our own echo
  useEffect(() => {
    const remote = live?.deck
    // rev 0 is a server that has just started: it must not send the talk back to the first slide
    if (remote && remote.rev > 0 && remote.by !== me) setPosition({ slide: clamp(remote.slide), step: remote.step })
  }, [live?.deck?.rev, live?.deck?.by, me])

  const send = useCallback((path: string, body: unknown) => {
    queue.current = queue.current.then(() =>
      // a screen opened by the doors sends no key: the server knows this browser by the speaker's pass
      api('/speaker/' + path, body, key === BY_DOORS ? {} : { 'X-Speaker-Key': key })
        .then(() => setError(''))
        .catch(e => setError((e as Error).message)))
  }, [key])

  const goTo = useCallback((to: number, step = 0) => {
    const slide = clamp(to)
    setPosition({ slide, step })
    if (!key) return
    const target = SLIDES[slide]
    const state = latest.current?.state
    // leaving an open vote closes it; arriving on a vote slide brings that poll to the phones
    if (state?.open && state.pollId !== target.pollId) send('poll', { pollId: state.pollId, open: false })
    if (target.pollId && state?.pollId !== target.pollId) send('poll', { pollId: target.pollId, open: false })
    send('deck', { slide, step, view: target.type, by: me })
  }, [key, me, send])

  // a screen unlocked after it was moved by hand puts the phones on its slide at once, not at the next move.
  // It never does so during an open vote (moving would close it), nor from the very start of the cover,
  // which would make the server forget what the room has seen: then this screen goes to the server's slide.
  const unlocked = useRef(!!key)
  useEffect(() => {
    if (!key || unlocked.current) return
    unlocked.current = true
    const server = latest.current?.deck
    const started = !!server && server.rev > 0
    if (started && (latest.current?.state.open || (position.slide === 0 && position.step === 0)))
      setPosition({ slide: clamp(server.slide), step: server.step })
    else if (position.slide > 0 || position.step > 0) goTo(position.slide, position.step)
  }, [key])

  // tell a restarted server where the talk is, so the phones and the recap catch up
  useEffect(() => {
    if (live?.deck?.rev === 0 && key && (position.slide > 0 || position.step > 0))
      send('deck', { ...position, view: SLIDES[position.slide].type, by: me })
  }, [live?.deck?.rev])

  const current = SLIDES[position.slide]
  const phase = current.pollId ? votePhase(live, current.pollId) : null

  const asked = !!live?.stage?.some(c => c.kind === 'asked')

  // with the key the join code goes up through the server, so the remote and the big screen agree;
  // without it this screen can still show the code on its own until its next move
  const [ownJoin, setOwnJoin] = useState(false)
  const joinShown = key ? !!live?.join : ownJoin
  const toggleJoin = useCallback(() => {
    if (key) send('join', { show: !latest.current?.join })
    else setOwnJoin(v => !v)
  }, [key, send])
  useEffect(() => setOwnJoin(false), [position.slide, position.step])

  const forward = useCallback(() => {
    if (joinShown) toggleJoin() // "next" first takes the code down
    else if (asked && key) send('slide/hide', {})
    else if (current.pollId && key && phase !== 'results') {
      send('poll', { pollId: current.pollId, open: phase === 'ready' })
    } else if (position.step < current.steps) goTo(position.slide, position.step + 1)
    else if (position.slide < SLIDES.length - 1) goTo(position.slide + 1)
  }, [joinShown, toggleJoin, asked, current, key, phase, position, goTo, send])

  // explicit vote controls, for the speaker's console (Next does the same in sequence)
  const setVote = useCallback((open: boolean) => {
    if (current.pollId && key) send('poll', { pollId: current.pollId, open })
  }, [current, key, send])

  const back = useCallback(() => {
    if (position.step > 0) goTo(position.slide, position.step - 1)
    else if (position.slide > 0) goTo(position.slide - 1, SLIDES[position.slide - 1].steps)
  }, [position, goTo])

  const reset = useCallback(() => {
    if (current.pollId && key && window.confirm('Reset this vote? Current results go back to zero.'))
      send('reset', { pollId: current.pollId })
  }, [current, key, send])

  const nextLabel = joinShown ? 'Take down the join code'
    : asked && key ? 'Take down the drafted slide'
    : current.pollId && key && phase !== 'results'
    ? { away: 'Show this vote', ready: 'Open voting', open: 'Close and show results' }[phase as 'away' | 'ready' | 'open']
    : 'Next'

  // without the key this screen can be browsed, but the phones stay where the server is
  const phonesAt = live?.now?.slide?.number ?? null
  const apart = !key && (phonesAt === null ? position.slide > 0 || position.step > 0 : phonesAt !== position.slide + 1)

  // wipes the votes, answers, questions and what the room has seen, and goes back to the cover
  const startOver = useCallback(() => {
    setPosition({ slide: 0, step: 0 })
    if (key) send('reset-all', {})
  }, [key, send])

  return { ...position, setVote, startOver, joinShown, toggleJoin, apart, phonesAt, current, phase, error, goTo, forward, back, reset, nextLabel }
}
