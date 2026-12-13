// Acme's programme for the day and the workshop reservation form. The same form is drawn inside the chat (as the
// A2UI ReserveForm component) and on the stand page (#programme). What people type goes straight to the programme
// service and from there to the ops team's sheet. It never goes to the AI agent.
import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { BrandLogo } from './BrandLogo'

export type Session = { id: string; kind: string; title: string; start: string; end?: string | null; room: string
  detail?: string | null; with?: string | null; bookable: boolean }
export type Slot = { session: Session; seats: number | null; seatsLeft: number | null }
export type Programme = { event: string; date: string; place: string; sessions: Slot[] }
type Booked = { id: string; sessionId: string; title: string; date: string; start: string; room: string }

type Lang = 'fr' | 'en'
const WORDS = {
  fr: {
    name: 'Nom et prénom', email: 'E-mail', company: 'Entreprise', send: 'Réserver ma place', sending: 'Envoi…',
    consent: 'J’accepte que Acme utilise ces informations pour gérer ma réservation (loi 09-08).',
    done: 'Place réservée', left: (n: number) => n === 1 ? '1 place restante' : n + ' places restantes', full: 'Complet',
    missing: (what: string[]) => 'Renseignez ' + what.join(', ') + '.', fields: ['votre nom', 'votre e-mail', 'votre entreprise'],
    consentNeeded: 'Cochez la case de consentement pour réserver.', badEmail: 'Vérifiez l’adresse e-mail.',
    see: (b: Booked) => `${short(b.title)}, le 12 décembre à ${b.start.replace(':', 'h')}, ${b.room}. Référence ${b.id}.`,
    another: 'Réserver une autre session',
  },
  en: {
    name: 'Full name', email: 'E-mail', company: 'Company', send: 'Reserve my place', sending: 'Sending…',
    consent: 'I agree that Acme uses these details to manage my reservation (Moroccan law 09-08).',
    done: 'Place reserved', left: (n: number) => n === 1 ? '1 place left' : n + ' places left', full: 'Full',
    missing: (what: string[]) => 'Fill in ' + what.join(', ') + '.', fields: ['your name', 'your e-mail', 'your company'],
    consentNeeded: 'Tick the consent box to reserve.', badEmail: 'Check the e-mail address.',
    see: (b: Booked) => `${short(b.title)}, 12 December at ${b.start}, ${b.room}. Reference ${b.id}.`,
    another: 'Reserve another session',
  },
}

const short = (title: string) => title.split(' :')[0]
export const when = (s: Session) => s.end ? `${s.start}–${s.end}` : s.start

/** The reservation form for one workshop. */
export function ReserveForm({ sessionId, title, time, room, seatsLeft, lang = 'en', source = 'chat', onDone, onAgain }: {
  sessionId: string; title: string; time: string; room: string; seatsLeft: number; lang?: Lang; source?: 'chat' | 'landing'
  onDone?: (booked: Booked) => void; onAgain?: () => void
}) {
  const t = WORDS[lang]
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [company, setCompany] = useState('')
  const [consent, setConsent] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [booked, setBooked] = useState<Booked | null>(null)

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    const missing = [name, email, company].map((v, i) => v.trim() ? '' : t.fields[i]).filter(Boolean)
    if (missing.length) return setError(t.missing(missing))
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) return setError(t.badEmail)
    if (!consent) return setError(t.consentNeeded)
    setBusy(true)
    setError('')
    try {
      const done = await api<Booked>('/programme/reserve', { sessionId, name, email, company, consent, source })
      setBooked(done)
      onDone?.(done)
    } catch (err) {
      setError((err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  if (booked) return (
    <div className="card reserved" role="status">
      <b>{t.done}</b>
      <p dir="auto">{t.see(booked)}</p>
      {onAgain && <button type="button" onClick={onAgain}>{t.another}</button>}
    </div>
  )
  return (
    <form className="card reserve" onSubmit={submit} noValidate>
      <div>
        <h2 dir="auto">{short(title)}</h2>
        <p className="note">{time} · {room} · {seatsLeft > 0 ? t.left(seatsLeft) : t.full}</p>
      </div>
      <label>{t.name}<input value={name} onChange={e => setName(e.target.value)} autoComplete="name" maxLength={80} /></label>
      <label>{t.email}<input type="email" value={email} onChange={e => setEmail(e.target.value)} autoComplete="email" maxLength={120} /></label>
      <label>{t.company}<input value={company} onChange={e => setCompany(e.target.value)} autoComplete="organization" maxLength={80} /></label>
      <label className="consent"><input type="checkbox" checked={consent} onChange={e => setConsent(e.target.checked)} />{t.consent}</label>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="p" type="submit" disabled={busy || seatsLeft === 0}>{busy ? t.sending : t.send}</button>
    </form>
  )
}

/** One line of the programme, in the chat. */
export function ProgrammeItem({ time, title, detail, tag, seatsLeft, onReserve }: {
  time: string; title: string; detail?: string; tag: string; seatsLeft?: number; onReserve?: () => void
}) {
  return (
    <div className="pitem">
      <time>{time}</time>
      <div>
        <b dir="auto">{title}</b>
        {detail && <span dir="auto">{detail}</span>}
        <span className="tag">{tag}{seatsLeft !== undefined && seatsLeft > 0 ? ' · ' + seatsLeft + ' left' : ''}</span>
        {onReserve && <button type="button" className="chip" onClick={onReserve}>Reserve</button>}
      </div>
    </div>
  )
}

/** The stand page: the day's programme and the form, in French, without the event code. */
export function ProgrammePage() {
  const [programme, setProgramme] = useState<Programme | null>(null)
  const [error, setError] = useState('')
  const [picked, setPicked] = useState('')
  const [round, setRound] = useState(0)
  const [again, setAgain] = useState(0)
  useEffect(() => { document.title = 'Acme à DemoConf 2026 · Programme et réservation' }, [])
  useEffect(() => {
    api<Programme>('/programme').then(setProgramme).catch(e => setError((e as Error).message))
  }, [round])

  if (!programme) return <main className="landing"><BrandLogo />{error ? <p className="error">{error}</p> : <p className="note">Chargement…</p>}</main>
  const of = (kinds: string[]) => programme.sessions.filter(s => kinds.includes(s.session.kind))
  const slot = programme.sessions.find(s => s.session.id === picked)
  const line = (s: Slot) => (
    <li className="pitem" key={s.session.id}>
      <time>{s.session.start.replace(':', 'h')}</time>
      <div>
        <b>{s.session.title}</b>
        <span>{[when(s.session).replaceAll(':', 'h'), s.session.room, s.session.with && 'avec ' + s.session.with, s.session.detail]
          .filter(Boolean).join(' · ')}</span>
        {s.session.bookable && (s.seatsLeft ?? 0) > 0 && (
          <button type="button" className={'chip' + (picked === s.session.id ? ' on' : '')} aria-pressed={picked === s.session.id}
            onClick={() => { setPicked(s.session.id); setTimeout(() => document.getElementById('reserver')?.scrollIntoView({ behavior: 'smooth' }), 0) }}>
            Réserver · {WORDS.fr.left(s.seatsLeft ?? 0)}</button>)}
        {s.session.bookable && s.seatsLeft === 0 && <span className="tag">Complet</span>}
      </div>
    </li>
  )
  return (
    <main className="landing" lang="fr">
      <header>
        <div className="row" style={{ justifyContent: 'space-between' }}><BrandLogo /><p className="k">Sponsor Platinum</p></div>
        <h1>Notre programme à {programme.event}</h1>
        <p className="note">Samedi 12 décembre 2026, {programme.place}</p>
      </header>
      <h2>Ateliers (sur réservation, places limitées)</h2>
      <ul className="plist">{of(['workshop']).map(line)}</ul>
      <h2>Workshop espace Acme (sur réservation, places limitées)</h2>
      <ul className="plist">{of(['stand']).map(line)}</ul>
      <h2>Retour d’expérience (accès libre)</h2>
      <ul className="plist">{of(['talk']).map(line)}</ul>
      <h2 id="reserver">Réserver ma place</h2>
      <div className="row">
        {programme.sessions.filter(s => s.session.bookable).map(s => (
          <button key={s.session.id} type="button" className={'chip' + (picked === s.session.id ? ' on' : '')}
            aria-pressed={picked === s.session.id} disabled={s.seatsLeft === 0} onClick={() => setPicked(s.session.id)}>
            {short(s.session.title)} · {s.session.start.replace(':', 'h')}</button>))}
      </div>
      {slot ? <ReserveForm key={slot.session.id + again} sessionId={slot.session.id} title={slot.session.title}
        time={when(slot.session).replaceAll(':', 'h')} room={slot.session.room} seatsLeft={slot.seatsLeft ?? 0} lang="fr" source="landing"
        onDone={() => setRound(r => r + 1)} onAgain={() => { setPicked(''); setAgain(a => a + 1) }} />
        : <p className="note">Choisissez une session ci-dessus.</p>}
      <footer className="note">Acme, sponsor Platinum d’DemoConf 2026. Vos informations servent uniquement à gérer votre réservation.</footer>
    </main>
  )
}
