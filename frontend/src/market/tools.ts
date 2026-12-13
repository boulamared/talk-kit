// The market's tools, run on the phone. The catalog (catalog.json) lists them; this file checks what the visitor
// typed and computes the answer. Nothing here is written by a model. Only the currency tool reaches out, and it
// sends only an amount's currencies to open.er-api.com.
import catalog from './catalog.json'

export type Lang = 'en' | 'fr'
type Text = { en: string; fr: string }
export type Input = {
  key: string; type: 'number' | 'slider' | 'enum' | 'text' | 'color'; label: Text; min?: number; max?: number
  default: string | number; ui?: string; options?: { id: string; en: string; fr: string }[]
}
export type Item = { id: string; icon: string; tool: string; name: Text; description: Text; reach: Text; keywords: string; inputs: Input[] }
/** What an answer looks like: one drawing per tool (Visuals.tsx). */
export type Art =
  | { kind: 'dice'; faces: 6 | 20; rolls: number[]; total?: string }
  | { kind: 'coin'; heads: boolean; label: string }
  | { kind: 'wheel'; names: string[]; winner: number }
  | { kind: 'timer'; seconds: number }
  | { kind: 'card'; value: string }
  | { kind: 'split'; people: number; each: string; parts: [string, string][]; tipShare: number }
  | { kind: 'exchange'; from: [string, string]; to: [string, string]; rate: string }
  | { kind: 'measure'; category: 'temp' | 'length' | 'mass' | 'volume'; from: string; to: string; level: number }
  | { kind: 'reels'; words: string[]; pools: string[][] }
  | { kind: 'clocks'; clocks: { city: string; hour: number; minute: number; time: string }[] }
  | { kind: 'contrast'; fg: string; bg: string; ratio: number; checks: [string, boolean][] }
export type Out = { title: string; art: Art; text?: string; source?: string }

export const items = catalog.items as unknown as Item[]
export const say = (t: Text, lang: Lang) => t[lang] ?? t.en
export const langOf = (code: string): Lang => (code === 'fr' ? 'fr' : 'en')
export class Refused extends Error {}
/** The capability a visitor's words ask for, if the catalog has one. */
export const find = (text: string) => items.find(i => new RegExp(i.keywords, 'iu').test(text))

const pick = <T,>(list: T[]) => list[crypto.getRandomValues(new Uint32Array(1))[0] % list.length]
const roll = (n: number) => 1 + (crypto.getRandomValues(new Uint32Array(1))[0] % n)
const num = (n: number, d = 2) => n.toLocaleString(undefined, { maximumFractionDigits: d })

/** What the visitor sent, checked against the capability's own inputs: out of range is refused, a stray choice falls back. */
export function clean(item: Item, args: Record<string, unknown>, lang: Lang) {
  const out: Record<string, string | number> = {}
  for (const f of item.inputs) {
    const raw = args[f.key]
    const given = raw !== undefined && raw !== null && raw !== ''
    if (f.type === 'number' || f.type === 'slider') {
      const n = given ? Number(raw) : Number(f.default)
      if (!Number.isFinite(n) || n < (f.min ?? -Infinity) || n > (f.max ?? Infinity))
        throw new Refused(lang === 'fr' ? `« ${say(f.label, lang)} » doit être entre ${f.min} et ${f.max}.` : `“${say(f.label, lang)}” must be between ${f.min} and ${f.max}.`)
      out[f.key] = n
    } else if (f.type === 'enum') out[f.key] = given && f.options!.some(o => o.id === String(raw)) ? String(raw) : f.default
    else if (f.type === 'color') out[f.key] = given && /^#[0-9a-f]{6}$/i.test(String(raw)) ? String(raw).toLowerCase() : f.default
    else out[f.key] = given ? String(raw).replace(/\s+/g, ' ').trim().slice(0, f.max ?? 100) : f.default
  }
  return out
}

// the conversion, the unit it starts from and the unit it gives
const UNITS: Record<string, [(v: number) => number, string, string]> = {
  'km-mi': [v => v * 0.621371, 'km', 'miles'], 'mi-km': [v => v / 0.621371, 'miles', 'km'], 'm-ft': [v => v * 3.28084, 'm', 'ft'], 'ft-m': [v => v / 3.28084, 'ft', 'm'],
  'cm-in': [v => v / 2.54, 'cm', 'in'], 'in-cm': [v => v * 2.54, 'in', 'cm'], 'kg-lb': [v => v * 2.20462, 'kg', 'lb'], 'lb-kg': [v => v / 2.20462, 'lb', 'kg'],
  'c-f': [v => v * 9 / 5 + 32, '°C', '°F'], 'f-c': [v => (v - 32) * 5 / 9, '°F', '°C'], 'l-gal': [v => v * 0.264172, 'L', 'gal'], 'gal-l': [v => v / 0.264172, 'gal', 'L'],
}
const CATEGORY: Record<string, 'temp' | 'length' | 'mass' | 'volume'> = {
  'c-f': 'temp', 'f-c': 'temp', 'kg-lb': 'mass', 'lb-kg': 'mass', 'l-gal': 'volume', 'gal-l': 'volume',
}
const POKER: Record<string, Text> = {
  '0': { en: 'Nothing to do, or already done.', fr: 'Rien à faire, ou déjà fait.' }, '1': { en: 'Trivial: a few minutes.', fr: 'Trivial : quelques minutes.' },
  '2': { en: 'Small and clear.', fr: 'Petit et clair.' }, '3': { en: 'Simple, no surprises.', fr: 'Simple, sans surprise.' },
  '5': { en: 'Medium: if the team hesitates, split it.', fr: 'Moyen : si l’équipe hésite, on le découpe.' }, '8': { en: 'Big: better split in two.', fr: 'Gros : mieux vaut le découper en deux.' },
  '13': { en: 'Very big: split it before the sprint.', fr: 'Très gros : à découper avant le sprint.' }, '21': { en: 'Too big for a sprint: split it.', fr: 'Trop gros pour un sprint : on le découpe.' },
  '?': { en: 'Not clear enough: ask questions before estimating.', fr: 'Pas assez clair : posez des questions avant d’estimer.' }, '☕': { en: 'A break first!', fr: 'Une pause d’abord !' },
}
const JARGON: Record<string, Record<Lang, string[][]>> = {
  agile: {
    en: [['We will', 'We absolutely must', 'Let’s'], ['synergise our backlog', 'align our rituals', 'unblock our velocity', 'challenge the user stories', 'iterate on our mindset'], ['to deliver value', 'in a spirit of continuous improvement', 'as an MVP', 'with a customer focus']],
    fr: [['Nous allons', 'Il faut absolument', 'On va'], ['synergiser notre backlog', 'aligner nos rituels', 'fluidifier la vélocité', 'challenger les user stories', 'itérer sur notre mindset'], ['pour livrer de la valeur', 'dans une logique d’amélioration continue', 'en mode MVP', 'avec un focus client']],
  },
  ai: {
    en: [['We will', 'We absolutely must', 'Let’s'], ['agentify our processes', 'prompt our roadmap', 'fine-tune our culture', 'orchestrate our copilots', 'industrialise RAG'], ['with a human in the loop', 'without hallucinating', 'end to end', 'in production by Monday']],
    fr: [['Nous allons', 'Il faut absolument', 'On va'], ['agentifier nos processus', 'prompter notre roadmap', 'fine-tuner notre culture', 'orchestrer nos copilotes', 'industrialiser le RAG'], ['avec un humain dans la boucle', 'sans halluciner', 'de bout en bout', 'en production dès lundi']],
  },
  cloud: {
    en: [['We will', 'We absolutely must', 'Let’s'], ['containerise our silos', 'scale our debt', 'go serverless', 'decommission the legacy', 'observe the unobservable'], ['multi-cloud', 'at scale', 'with zero downtime', 'in a cloud-native way']],
    fr: [['Nous allons', 'Il faut absolument', 'On va'], ['conteneuriser nos silos', 'scaler notre dette', 'migrer vers le serverless', 'décommissionner le legacy', 'observer l’inobservable'], ['en multi-cloud', 'à l’échelle', 'avec zéro downtime', 'dans une approche cloud-native']],
  },
}
const ZONES: [string, string][] = [['Paris', 'Europe/Paris'], ['New York', 'America/New_York'], ['Dubai', 'Asia/Dubai'], ['Tokyo', 'Asia/Tokyo'], ['São Paulo', 'America/Sao_Paulo']]
const lum = (hex: string) => {
  const c = [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16) / 255).map(v => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4))
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
}
function offset(zone: string, at: Date) {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-US', { timeZone: zone, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric' }).formatToParts(at).map(x => [x.type, Number(x.value)]))
  return (Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second) - at.getTime()) / 60000
}
const rates = new Map<string, { at: number; table: Record<string, number> }>()
async function rate(from: string, to: string, lang: Lang, fetchImpl: typeof fetch) {
  const down = new Refused(lang === 'fr' ? 'Les taux ne sont pas disponibles pour le moment.' : 'Rates are not available right now.')
  let known = rates.get(from)
  if (!known || Date.now() - known.at > 30 * 60_000) {
    try {
      const res = await fetchImpl(`https://open.er-api.com/v6/latest/${from}`, { signal: AbortSignal.timeout(6000) })
      const body = await res.json()
      if (!res.ok || body.result !== 'success') throw new Error('rates')
      known = { at: Date.now(), table: body.rates }
      rates.set(from, known)
    } catch { throw down }
  }
  if (!(known.table[to] > 0)) throw down
  return known.table[to]
}

export async function run(item: Item, args: Record<string, unknown>, lang: Lang, fetchImpl: typeof fetch = fetch): Promise<Out> {
  const a = clean(item, args, lang)
  const fr = lang === 'fr'
  const title = say(item.name, lang)
  switch (item.tool) {
    case 'currency': {
      const r = await rate(String(a.from), String(a.to), lang, fetchImpl), v = Number(a.amount) * r
      return { title, art: { kind: 'exchange', from: [num(Number(a.amount)), String(a.from)], to: [num(v), String(a.to)], rate: `1 ${a.from} = ${num(r, 4)} ${a.to}` }, source: fr ? 'open.er-api.com, taux du jour' : 'open.er-api.com, today’s rate' }
    }
    case 'units': {
      const [f, unit, into] = UNITS[String(a.kind)], v = f(Number(a.value))
      const celsius = a.kind === 'c-f' ? Number(a.value) : v
      // how full the thermometer is, from -20 °C to 50 °C
      const level = Math.min(1, Math.max(0.04, (celsius + 20) / 70))
      return { title, art: { kind: 'measure', category: CATEGORY[String(a.kind)] ?? 'length', from: `${num(Number(a.value))} ${unit}`, to: `${num(v)} ${into}`, level } }
    }
    case 'split': {
      const bill = Number(a.bill), tip = bill * Number(a.tip) / 100, total = bill + tip, people = Number(a.people)
      return { title, art: { kind: 'split', people, each: num(total / people), tipShare: total > 0 ? tip / total : 0, parts: [[fr ? 'Addition' : 'Bill', num(bill)], [`${fr ? 'Pourboire' : 'Tip'} ${a.tip} %`, num(tip)], ['Total', num(total)]] } }
    }
    case 'timer': { const o = item.inputs[0].options!.find(x => x.id === a.preset)!; return { title: say(o, lang), art: { kind: 'timer', seconds: Number(a.preset) * 60 } } }
    case 'dice': {
      if (a.what === 'coin') {
        const heads = roll(2) === 1
        return { title: fr ? 'Pile ou face' : 'Coin flip', art: { kind: 'coin', heads, label: heads ? (fr ? 'Face' : 'Heads') : (fr ? 'Pile' : 'Tails') } }
      }
      const faces = a.what === 'd20' ? 20 : 6, rolls = Array.from({ length: Number(a.count) }, () => roll(faces))
      return { title: `d${faces}`, art: { kind: 'dice', faces, rolls, total: rolls.length > 1 ? String(rolls.reduce((x, y) => x + y, 0)) : undefined } }
    }
    case 'wheel': {
      const list = [...new Set(String(a.names).split(/[,;\n]/).map(n => n.trim().slice(0, 30)).filter(Boolean))].slice(0, 20)
      if (list.length < 2) throw new Refused(fr ? 'Donnez au moins deux noms, séparés par des virgules.' : 'Give at least two names, separated by commas.')
      return { title: fr ? 'La roue tourne' : 'Spin the wheel', art: { kind: 'wheel', names: list, winner: roll(list.length) - 1 } }
    }
    case 'poker': return { title: `${fr ? 'Carte' : 'Card'} ${a.card}`, art: { kind: 'card', value: String(a.card) }, text: say(POKER[String(a.card)], lang) }
    case 'buzz': {
      const pools = JARGON[String(a.theme)][lang]
      return { title: fr ? 'En réunion' : 'In the meeting', art: { kind: 'reels', pools, words: pools.map(pick) } }
    }
    case 'zones': {
      const m = /^([01]?\d|2[0-3]):([0-5]\d)$/.exec(String(a.time))
      if (!m) throw new Refused(fr ? 'Donnez l’heure ainsi : 10:30.' : 'Give the time like this: 10:30.')
      const guess = new Date(Date.UTC(2026, 11, 12, Number(m[1]), Number(m[2])))
      const instant = new Date(guess.getTime() - offset('Africa/Casablanca', guess) * 60000)
      const show = (zone: string) => new Intl.DateTimeFormat('en-GB', { timeZone: zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(instant)
      const clocks = ([['Casablanca', 'Africa/Casablanca'], ...ZONES] as [string, string][]).map(([city, zone]) => {
        const time = show(zone), [hour, minute] = time.split(':').map(Number)
        return { city, hour, minute, time }
      })
      return { title: fr ? `Il est ${a.time} à Casablanca` : `It is ${a.time} in Casablanca`, art: { kind: 'clocks', clocks }, source: fr ? 'Heures du 12 décembre 2026' : 'Times on 12 December 2026' }
    }
    case 'contrast': {
      const [p, q] = [lum(String(a.fg)), lum(String(a.bg))], ratio = (Math.max(p, q) + 0.05) / (Math.min(p, q) + 0.05)
      return { title, art: { kind: 'contrast', fg: String(a.fg), bg: String(a.bg), ratio,
        checks: [[fr ? 'Texte courant AA' : 'Body text AA', ratio >= 4.5], [fr ? 'Grand texte AA' : 'Large text AA', ratio >= 3], [fr ? 'Texte courant AAA' : 'Body text AAA', ratio >= 7]] } }
    }
    default: throw new Refused('Unknown capability.')
  }
}
