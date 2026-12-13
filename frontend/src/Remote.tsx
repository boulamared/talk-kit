// The speaker's phone: the same moves as the keyboard on the big screen, plus notes.
import type { Poll, Snapshot } from './api'
import { SLIDES, useSlides } from './deck/slides'
import { useDeck } from './deck/useDeck'
import { useNotes } from './deck/useNotes'

export function Remote({ polls, live, speakerKey }: { polls: Poll[]; live: Snapshot | null; speakerKey: string }) {
  const slides = useSlides(speakerKey)
  if (slides === 'ready') return <Controls polls={polls} live={live} speakerKey={speakerKey} />
  return <div className="card"><p className={typeof slides === 'object' ? 'error' : 'note'}>{typeof slides === 'object' ? slides.error : 'Loading the slides…'}</p></div>
}

function Controls({ polls, live, speakerKey }: { polls: Poll[]; live: Snapshot | null; speakerKey: string }) {
  const deck = useDeck(live, speakerKey)
  const notes = useNotes(speakerKey)
  const title = (i: number) => polls.find(p => p.id === SLIDES[i]?.pollId)?.q ?? SLIDES[i]?.title ?? 'End'
  return (
    <div className="card">
      <p className="k">Slide {deck.slide + 1} / {SLIDES.length}{deck.phase ? ' · ' + (deck.phase === 'away' ? 'not on phones yet' : 'vote ' + deck.phase) : ''}</p>
      <h2>{title(deck.slide)}</h2>
      {deck.current.steps > 0 && <p className="note">{deck.step} of {deck.current.steps} reveals shown</p>}
      {notes?.[deck.slide] && <p>{notes[deck.slide]}</p>}
      <button className="p big-next" onClick={deck.forward}>{deck.nextLabel} ▶</button>
      {deck.current.pollId && (
        <div className="row">
          <button className={deck.phase === 'open' ? '' : 'p'} disabled={deck.phase === 'open'} onClick={() => deck.setVote(true)}>
            {deck.phase === 'results' ? 'Reopen voting' : 'Open voting'}</button>
          <button className={deck.phase === 'open' ? 'p' : ''} disabled={deck.phase !== 'open'} onClick={() => deck.setVote(false)}>Close voting</button>
          <span className="note">{deck.phase === 'open' ? `Voting is open${live?.results ? ' · ' + live.results.total + ' vote' + (live.results.total === 1 ? '' : 's') : ''}`
            : deck.phase === 'results' ? 'Voting is closed' : 'Voting has not opened yet'}</span>
        </div>
      )}
      <label className="slidepick">Go to slide
        <select value={deck.slide} onChange={e => {
          const to = Number(e.target.value)
          const open = live?.state.open
          if (!open || window.confirm('A vote is open. Going to another slide closes it. Go anyway?')) deck.goTo(to)
          else e.target.value = String(deck.slide)
        }}>
          {SLIDES.map((s, i) => (
            <option key={i} value={i}>{i + 1}. {polls.find(p => p.id === s.pollId)?.k ?? (s.title || s.type)}</option>
          ))}
        </select>
      </label>
      <div className="row">
        <button onClick={deck.back}>◀ Back</button>
        <button onClick={() => deck.goTo(deck.slide + 1)}>Skip slide</button>
        <button onClick={deck.toggleJoin} aria-pressed={deck.joinShown}>{deck.joinShown ? 'Hide join code' : 'Show join code'}</button>
        {deck.current.pollId && <button onClick={deck.reset}>Reset this vote</button>}
      </div>
      <div className="row">
        <button onClick={() => { if (window.confirm('Start over? This deletes every vote, answer and question, and goes back to the first slide.')) deck.startOver() }}>Start over (reset everything)</button>
      </div>
      {deck.error && <p className="error">{deck.error}</p>}
      <p className="note">Next: {title(deck.slide + 1)}</p>
    </div>
  )
}
