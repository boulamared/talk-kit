// The speaker's side of "Ask the deck": a private draft, previewed exactly as it would look, and shown on
// the big screen only when the speaker says so.
import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { StageSurface } from './a2ui/StageSurface'
import { api, type A2uiMessage, type Snapshot } from './api'
import './deck/deck.css'
import { BY_DOORS } from './deck/slides'

type View = {
  draft: { id: string; question: string; status: 'drafting' | 'ready' | 'failed'; covered: boolean; millis: number | null } | null
  preview: A2uiMessage | null
  onScreen: boolean
}

export function useSlideDraft(live: Snapshot | null, speakerKey: string) {
  const [view, setView] = useState<View | null>(null)
  const [error, setError] = useState('')
  const auth: Record<string, string> = speakerKey === BY_DOORS ? {} : { 'X-Speaker-Key': speakerKey }
  const shown = !!live?.stage?.some(c => c.kind === 'asked')

  useEffect(() => {
    api<View>('/speaker/slide', undefined, auth).then(setView).catch(e => setError(e.message))
  }, [live?.draft, shown])

  const act = (path: string, body: unknown = {}) => api<View>('/speaker/slide' + path, body, auth)
    .then(v => { setView(v); setError('') })
    .catch(e => setError(e.message))

  return { view, error, act }
}

/** A big-screen card drawn small, exactly as the room would see it. */
export function Preview({ message, className = 'asked' }: { message: A2uiMessage; className?: string }) {
  const box = useRef<HTMLDivElement>(null)
  const [scale, setScale] = useState(0.3)
  useLayoutEffect(() => {
    const watch = new ResizeObserver(([entry]) => setScale(entry.contentRect.width / 1920))
    watch.observe(box.current!)
    return () => watch.disconnect()
  }, [])
  const id = message.createSurface!.surfaceId
  return (
    <div className="deck preview" data-theme="light" ref={box}>
      <div className="canvas" style={{ transform: `scale(${scale})` }}>
        <section className={className}><StageSurface key={id} card={{ id, create: message }} fallback={<p>This draft cannot be drawn.</p>} /></section>
      </div>
    </div>
  )
}

export function DraftPanel({ view, error, act }: ReturnType<typeof useSlideDraft>) {
  const draft = view?.draft
  if (!draft) return error ? <p className="error">{error}</p> : null
  return (
    <div className="card" role="group" aria-label="Drafted slide">
      <p className="k">Drafted slide · {view.onScreen ? 'on the big screen now' : 'only you can see this'}</p>
      <p dir="auto">“{draft.question}”</p>
      {draft.status === 'drafting' && <p className="by working">The AI is drafting. Carry on with the talk if you like.</p>}
      {draft.status === 'failed' && <p>No usable draft came back. Skip it, or try the question again.</p>}
      {draft.status === 'ready' && view.preview && (
        <>
          <Preview message={view.preview} />
          <p className="note">
            Made in {((draft.millis ?? 0) / 1000).toFixed(1)} s. {draft.covered
              ? 'The numbered lines come word for word from the talk content. The AI chose them and wrote the headline and closing question: check that they fit.'
              : 'The AI found nothing in the talk content that answers this.'}
          </p>
        </>
      )}
      <div className="row">
        {draft.status === 'ready' && !view.onScreen && (
          <button className="p" onClick={() => act('/show', { draftId: draft.id })}>Show on the big screen</button>
        )}
        {view.onScreen && <button className="p" onClick={() => act('/hide')}>Take it down</button>}
        <button onClick={() => act('/discard')}>{draft.status === 'drafting' ? 'Cancel' : 'Discard'}</button>
      </div>
      {error && <p className="error">{error}</p>}
    </div>
  )
}
