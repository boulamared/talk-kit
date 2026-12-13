// The slides are not part of the app's files: the server hands them out for the speaker key, or while the doors are
// open to a browser holding the speaker's pass, so no one can read them before the speaker opens them. scripts/export-deck.py copies slides.html to the server,
// without the speaker notes. The markup comes from the project's own source, so it is trusted.
import { useCallback, useEffect, useState } from 'react'
import { api } from '../api'

export type Slide = {
  type: 'slide' | 'vote' | 'recap' | 'join' | 'questions' | 'open' | 'usage' | 'guard' | 'command'
  className: string
  html: { __html: string }
  steps: number
  title: string
  /** line this slide adds to the recap, if marked data-recap */
  recap: string
  pollId: string | null
}

/** Empty until useSlides has loaded them; the screens that use it render nothing from the deck before then. */
export let SLIDES: Slide[] = []

function parse(source: string): Slide[] {
  return [...new DOMParser().parseFromString(source, 'text/html').querySelectorAll('section')].map(s => ({
    type: s.dataset.type === 'vote' ? 'vote' : s.dataset.type === 'summary' ? 'recap' : s.dataset.type === 'join' ? 'join' : s.dataset.type === 'questions' ? 'questions' : s.dataset.type === 'open' ? 'open' : s.dataset.type === 'usage' ? 'usage' : s.dataset.type === 'guard' ? 'guard' : s.dataset.type === 'command' ? 'command' : 'slide',
    className: s.className,
    html: { __html: s.innerHTML },
    steps: s.querySelectorAll('[data-step]').length,
    title: s.querySelector('h1,h2')?.textContent?.trim() ?? '',
    recap: s.hasAttribute('data-recap') ? s.dataset.key ?? '' : '',
    pollId: s.dataset.id ?? null,
  }))
}

export type DeckLang = 'fr' | 'en'
export const currentDeckLang = () => deckLang
const LANG_KEY = 'aem-deck-lang'
// the talk is given in French; L on the big screen switches, and this browser remembers it
let deckLang: DeckLang = (() => { try { return localStorage.getItem(LANG_KEY) === 'en' ? 'en' : 'fr' } catch { return 'fr' } })()
let parsed: Record<DeckLang, Slide[]> | null = null

/** The deck's language, and the switch to the other one. Both versions have the same slides and steps. */
export function useDeckLang(): [DeckLang, () => void] {
  const [lang, setLang] = useState(deckLang)
  const toggle = useCallback(() => {
    deckLang = deckLang === 'fr' ? 'en' : 'fr'
    try { localStorage.setItem(LANG_KEY, deckLang) } catch { /* private browsing */ }
    if (parsed) SLIDES = parsed[deckLang]
    setLang(deckLang)
  }, [])
  return [lang, toggle]
}

let loading: { key: string; done: Promise<void> } | null = null

/** The pass instead of a key: the server checks this browser's speaker pass and that the doors are open. */
export const BY_DOORS = '@doors'

/** The headers of a speaker call: the key, or none for a screen opened by the doors. */
export const speakerHeaders = (speakerKey: string): Record<string, string> =>
  speakerKey === BY_DOORS ? {} : { 'X-Speaker-Key': speakerKey }

function load(speakerKey: string): Promise<void> {
  if (loading?.key !== speakerKey) {
    const done = api<{ html: string; fr: string }>('/speaker/slides', undefined, speakerKey === BY_DOORS ? {} : { 'X-Speaker-Key': speakerKey })
      .then(({ html, fr }) => { parsed = { en: parse(html), fr: parse(fr) }; SLIDES = parsed[deckLang] })
    loading = { key: speakerKey, done }
    done.catch(() => { if (loading?.done === done) loading = null })
  }
  return loading.done
}

/**
 * 'locked' without a key, then 'loading', 'ready', or the server's refusal (a wrong key, for example). The key may
 * be BY_DOORS, for a screen opened by the doors.
 */
export function useSlides(speakerKey: string): 'locked' | 'loading' | 'ready' | { error: string } {
  const [state, setState] = useState<'loading' | 'ready' | { error: string }>(SLIDES.length ? 'ready' : 'loading')
  useEffect(() => {
    if (!speakerKey) return
    let gone = false
    setState(SLIDES.length ? 'ready' : 'loading')
    load(speakerKey).then(() => { if (!gone) setState('ready') }, e => { if (!gone) setState({ error: (e as Error).message }) })
    return () => { gone = true }
  }, [speakerKey])
  return speakerKey ? state : 'locked'
}
