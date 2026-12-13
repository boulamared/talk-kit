// The phone in the language its owner picks: English, French or Arabic. The big screen keeps the speaker's language.
//
// Everything the phone shows, its own words, the cards the server sends, the live bar, the votes and the slides the
// room has seen, is written in English. This layer watches the screen and swaps each text for its translation, so a
// change of language also changes what is already on screen. The app's own words and the cards come in one file;
// the talk's text (slides, votes) is asked for piece by piece, only once the phone has it, so a translation never
// tells a phone anything the big screen has not shown.
import { useSyncExternalStore } from 'react'

export type Lang = 'en' | 'fr' | 'ar'
export const LANGS: { code: Lang; name: string; short: string }[] = [
  { code: 'en', name: 'English', short: 'EN' },
  { code: 'fr', name: 'Français', short: 'FR' },
  { code: 'ar', name: 'العربية', short: 'ع' },
]
const KEY = 'aem-lang'

function initial(): Lang {
  try {
    const kept = localStorage.getItem(KEY)
    if (kept === 'en' || kept === 'fr' || kept === 'ar') return kept
  } catch { /* private browsing */ }
  const asked = (navigator.language || 'en').slice(0, 2)
  return asked === 'fr' || asked === 'ar' ? asked : 'en'
}

let lang: Lang = initial()
const listeners = new Set<() => void>()
const tell = () => listeners.forEach(l => l())

export const currentLang = () => lang
export function useLang(): [Lang, (next: Lang) => void] {
  const now = useSyncExternalStore(l => { listeners.add(l); return () => listeners.delete(l) }, () => lang)
  return [now, setLang]
}
export function setLang(next: Lang) {
  if (next === lang) return
  lang = next
  try { localStorage.setItem(KEY, next) } catch { /* private browsing */ }
  void load()
  tell()
}

/** The big screen's language: like setLang, but it leaves the language chosen for the phone view alone. */
export function showIn(next: Lang) {
  if (next === lang) return
  lang = next
  void load()
  tell()
}

/** Whether this phone has chosen a language yet (the welcome asks once). */
export const langChosen = () => { try { return !!localStorage.getItem(KEY) } catch { return true } }

// ---- the dictionary for the current language

type Pattern = { re: RegExp; to: string }
let exact = new Map<string, string>()
let patterns: Pattern[] = []
/** Texts already asked of the server for this language, found or not. */
let asked = new Set<string>()
let loaded: Lang = 'en'

const normal = (text: string) => text.trim().replace(/\s+/g, ' ')
const escape = (text: string) => text.replace(/[.*+?^$()|[\]\\]/g, '\\$&')

async function load() {
  const want = lang
  const nextExact = new Map<string, string>(), nextPatterns: Pattern[] = []
  if (want !== 'en') {
    try {
      const response = await fetch('/api/translate/common?lang=' + want)
      const all = response.ok ? await response.json() as Record<string, string> : {}
      if (lang !== want) return
      for (const [english, translated] of Object.entries(all)) {
        if (english.includes('{n}') || english.includes('{*}')) {
          // the holes become groups; everything between them is matched as written
          const re = new RegExp('^' + english.split(/(\{n\}|\{\*\})/).map(piece =>
            piece === '{n}' ? '(\\d+(?:[.,]\\d+)?)' : piece === '{*}' ? '(.+?)' : escape(piece)).join('') + '$')
          nextPatterns.push({ re, to: translated })
        } else nextExact.set(english, translated)
      }
    } catch { /* offline: English stays */ }
  }
  if (lang !== want) return
  // only now: until the file is here, nothing is asked of the server and nothing counts as missing
  exact = nextExact; patterns = nextPatterns; asked = new Set(); loaded = want
  missing.clear()
  refresh()
}

/** One whole text, from the file or from what the server already said. */
function whole(key: string): string | null {
  const found = exact.get(key)
  if (found !== undefined) return found
  for (const p of patterns) {
    const m = p.re.exec(key)
    if (!m) continue
    let i = 1
    // each hole of the translation takes the next captured piece, itself translated when it can be
    return p.to.replace(/\{n\}|\{\*\}/g, () => { const part = m[i++] ?? ''; return whole(part) ?? part })
  }
  return null
}

/**
 * The text in the current language, or null when there is no translation (yet). A text made of pieces joined by
 * " · " is translated piece by piece, the longest run of pieces with a translation first; with learn, the runs with
 * none are asked of the server (the talk's text is only there).
 */
export function translate(text: string, learn = false): string | null {
  if (lang === 'en' || loaded !== lang) return null
  const key = normal(text)
  if (!key || !/\p{L}/u.test(key)) return null
  const done = whole(key)
  if (done !== null) return done
  const parts = key.split(' · ')
  if (parts.length === 1) { if (learn) ask(key); return null }
  const out: string[] = []
  let any = false
  let unknown: string[] = []
  const flush = () => { if (unknown.length && learn) ask(unknown.join(' · ')); unknown = [] }
  for (let i = 0; i < parts.length;) {
    let end = parts.length
    let found: string | null = null
    for (; end > i; end--) { found = whole(parts.slice(i, end).join(' · ')); if (found !== null) break }
    if (found !== null) { flush(); out.push(found); any = true; i = end }
    else { unknown.push(parts[i]); out.push(parts[i]); i++ }
  }
  flush()
  return any ? out.join(' · ') : null
}

/** The phone's own words, for code that builds text itself (an alert, a message the app writes). */
export const t = (english: string) => translate(english) ?? english

// ---- asking the server for texts the common file does not have (the talk's)

const waiting = new Set<string>()
let flush: number | undefined
function ask(text: string) {
  const key = normal(text)
  if (asked.has(key) || key.length > 2000) return
  asked.add(key)
  waiting.add(key)
  if (flush === undefined) flush = window.setTimeout(send, 30)
}
async function send() {
  flush = undefined
  const texts = [...waiting].slice(0, 150)
  texts.forEach(t => waiting.delete(t))
  if (waiting.size) flush = window.setTimeout(send, 30)
  const want = lang
  try {
    const response = await fetch('/api/translate', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AEM': '1' },
      body: JSON.stringify({ lang: want, texts }),
    })
    if (!response.ok || lang !== want) return
    const { translations } = await response.json() as { translations: Record<string, string> }
    for (const [english, translated] of Object.entries(translations)) exact.set(normal(english), translated)
    if (Object.keys(translations).length) refresh()
  } catch { /* stays in English */ }
}

// ---- the screen

const ATTRIBUTES = ['placeholder', 'aria-label', 'title', 'alt']
type Kept = { src: string; out: string }
const texts = new WeakMap<Text, Kept>()
const attrs = new WeakMap<Element, Record<string, Kept>>()
const roots = new Set<HTMLElement>()
/** In development, the texts with no translation, to find what the dictionary misses. */
const missing = new Set<string>()
if (import.meta.env.DEV) (window as unknown as { aemMissing: Set<string> }).aemMissing = missing

const skip = (el: Element | null) => !!el?.closest('[translate="no"], textarea, script, style, pre, code')

/** Puts one text in the current language, keeping the English it came from. */
function swap(current: string, kept: Kept | undefined): { src: string; show: string } {
  // what is there is either our own translation (so the English is kept) or new text from the app
  const src = kept && current === kept.out ? kept.src : current
  const core = src.trim()
  if (!core) return { src, show: src }
  let show = src
  if (lang !== 'en' && loaded === lang) {
    const done = translate(core, true)
    if (done !== null) show = src.replace(core, done)
    else if (import.meta.env.DEV && /\p{L}/u.test(core)) missing.add(normal(core))
  }
  return { src, show }
}

function text(node: Text) {
  if (skip(node.parentElement)) return
  const current = node.nodeValue ?? ''
  const { src, show } = swap(current, texts.get(node))
  texts.set(node, { src, out: show })
  if (show !== current) node.nodeValue = show
}

function element(el: Element) {
  // a text box's typed value is never touched, but its placeholder and label are the app's words
  if (el.closest('[translate="no"], script, style, pre, code')) return
  for (const name of ATTRIBUTES) {
    const current = el.getAttribute(name)
    if (current === null) continue
    const all = attrs.get(el) ?? {}
    const { src, show } = swap(current, all[name])
    all[name] = { src, out: show }
    attrs.set(el, all)
    if (show !== current) el.setAttribute(name, show)
  }
}

function walk(node: Node) {
  if (node.nodeType === Node.TEXT_NODE) return text(node as Text)
  if (node.nodeType !== Node.ELEMENT_NODE) return
  element(node as Element)
  const all = document.createTreeWalker(node, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT)
  for (let n = all.nextNode(); n; n = all.nextNode()) {
    if (n.nodeType === Node.TEXT_NODE) text(n as Text)
    else element(n as Element)
  }
}

function refresh() {
  for (const root of roots) walk(root)
}

/** Keeps everything under root in the current language until the returned function is called. */
export function translateScreen(root: HTMLElement): () => void {
  roots.add(root)
  const watch = new MutationObserver(changes => {
    for (const change of changes) {
      if (change.type === 'characterData') text(change.target as Text)
      else if (change.type === 'attributes') element(change.target as Element)
      else change.addedNodes.forEach(walk)
    }
  })
  watch.observe(root, { subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: ATTRIBUTES })
  if (loaded !== lang) void load()
  else walk(root)
  return () => { watch.disconnect(); roots.delete(root) }
}

/** Arabic reads right to left. */
export function useDirection() {
  const [now] = useLang()
  return now === 'ar' ? 'rtl' : 'ltr'
}
