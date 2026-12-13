// Our A2UI catalog: the only components the agent can put on a phone, each drawn by our own code.
// It mirrors backend/src/main/resources/a2ui/catalog.json, which the server validates every message against.
// Values arrive as data and are rendered as text, never as HTML.
import { NowPanel } from './NowPanel'
import { createComponentImplementation } from '@a2ui/react'
import { Catalog } from '@a2ui/web_core'
import { CommonSchemas } from '@a2ui/web_core/v1_0'
import { z } from 'zod'
import type { Invoice, Results, Step, Wire } from '../api'
import { Chart } from '../Generated'
import { TalkSlot, Weather } from './companion'
import { McpExplorer } from './McpExplorer'
import { Chevron, Marked, NamedIcon, OptionIcon } from '../icons'
import { CompanionNote } from '../Companion'
import { ProgrammeItem } from '../Programme'
import { CvStart, MeetingStart, ReserveStart } from '../Booking'
import { ART, ShopArt } from './ShopArt'

export const CATALOG_ID = 'urn:demo-conf:a2ui:catalog:v1'

const { ChildList, Action, DynamicString: Str, DynamicValue: Value } = CommonSchemas

const text = (value: unknown) => (typeof value === 'string' || typeof value === 'number' ? String(value) : '')
const number = (value: unknown) => (typeof value === 'number' && Number.isFinite(value) ? value : 0)
const list = <T,>(value: unknown) => (Array.isArray(value) ? (value as T[]) : [])

type Render = (id: string, basePath?: string) => React.ReactNode
/** A child list is either ids, or ids with the data path each one is bound to. */
const draw = (children: unknown, buildChild: Render) =>
  list<string | { id: string; basePath?: string }>(children).map(c =>
    typeof c === 'string' ? <Slot key={c}>{buildChild(c)}</Slot>
      : <Slot key={c.id + (c.basePath ?? '')}>{buildChild(c.id, c.basePath)}</Slot>)
const Slot = ({ children }: { children: React.ReactNode }) => <>{children}</>

const container = (name: string, className: string) =>
  createComponentImplementation({ name, schema: z.object({ children: ChildList }) },
    ({ props, buildChild }) => <div className={className}>{draw(props.children, buildChild)}</div>)

const words = (name: string, render: (value: string) => React.ReactNode) =>
  createComponentImplementation({ name, schema: z.object({ text: Str }) }, ({ props }) => <>{render(text(props.text))}</>)

const pretty = (raw: unknown) => {
  try {
    return JSON.stringify(typeof raw === 'string' ? JSON.parse(raw) : raw, null, 2)
  } catch {
    return String(raw)
  }
}

const components = [
  container('Column', 'a-column'),
  container('Row', 'row'),
  container('Card', 'card'),
  // a yes or no that sits inside a larger card, so it must stand out from it
  container('Decision', 'card decision'),

  createComponentImplementation(
    { name: 'Choices', schema: z.object({ layout: z.enum(['cards', 'grid', 'spectrum', 'list']).optional(), children: ChildList }) },
    ({ props, buildChild }) => <div className={'choices ' + (props.layout ?? 'cards')}>{draw(props.children, buildChild)}</div>),

  // tic-tac-toe: the server sends the marks and makes only free squares on the person's turn tappable
  container('Board', 'ttt-board'),
  createComponentImplementation(
    { name: 'Cell', schema: z.object({ mark: z.enum(['X', 'O', '']), label: z.string().max(40), win: z.boolean().optional(), action: Action.optional() }) },
    ({ props }) => (
      <button type="button" className={'ttt-cell' + (props.win ? ' win' : '') + (props.mark ? ' ' + props.mark.toLowerCase() : '')}
        aria-label={props.label} disabled={!props.action} onClick={() => props.action?.()}>{props.mark}</button>
    )),

  createComponentImplementation(
    { name: 'VoteOption', schema: z.object({ label: Str, icon: z.string().max(12).optional(), hint: Str.optional(), action: Action }) },
    ({ props }) => {
      const hint = text(props.hint)
      return (
        <button type="button" className={'choice' + (hint ? ' hinted' : '')} onClick={() => props.action?.()}>
          {props.icon && <OptionIcon icon={props.icon} />}
          {hint
            ? <><span className="words"><span dir="auto">{text(props.label)}</span><small dir="auto">{hint}</small></span><Chevron /></>
            : <span>{text(props.label)}</span>}
        </button>
      )
    }),

  words('Heading', t => <h2 dir="auto"><Marked text={t} size={20} /></h2>),
  words('Headline', t => <h2 className="headline" dir="auto">{t}</h2>),
  words('Text', t => <p dir="auto"><Marked text={t} /></p>),
  // a note starting with ✦ is the companion's signature on what it designed: the companion shows beside it
  words('Note', t => t.startsWith('✦ ')
    ? <p className="note signed"><CompanionNote text={t.slice(2)} /></p>
    : <p className="note" dir="auto"><Marked text={t} size={14} /></p>),
  words('Kicker', t => <p className="k">{t}</p>),
  words('Provocation', t => <div className="provocation"><p dir="auto">{t}</p></div>),

  createComponentImplementation({ name: 'Bullets', schema: z.object({ items: z.array(Str).max(8) }) },
    ({ props }) => <ul className="agenda">{list(props.items).map((item, i) => <li key={i} dir="auto">{text(item)}</li>)}</ul>),

  createComponentImplementation({ name: 'Button', schema: z.object({ label: Str, primary: z.boolean().optional(), icon: z.string().max(12).optional(), action: Action }) },
    ({ props }) => (
      <button type="button" className={props.primary ? 'p' : ''} onClick={() => props.action?.()}>
        <NamedIcon name={props.icon} /><Marked text={text(props.label)} /></button>
    )),

  createComponentImplementation({ name: 'Link', schema: z.object({ label: Str, url: z.string() }) },
    ({ props }) => {
      const url = String(props.url)
      // a PDF the app serves itself is downloaded; anything else must be https and opens apart
      const file = /^\/[\w-]+\.pdf$/.test(url)
      return file || url.startsWith('https://')
        ? <a className="btn chip" href={url} download={file || undefined} target="_blank" rel="noreferrer">{text(props.label)}<NamedIcon name={file ? 'download' : 'link'} size={14} /></a>
        : null
    }),

  createComponentImplementation(
    { name: 'ResultChart', schema: z.object({ chart: z.enum(['bars', 'donut', 'podium']), highlight: z.number().int().optional(), results: Value, total: Value }) },
    ({ props }) => (
      <Chart style={props.chart} highlight={number(props.highlight)}
        results={{ total: number(props.total), results: list<Results['results'][number]>(props.results) } as Results} />
    )),

  createComponentImplementation({ name: 'Spotlight', schema: z.object({ label: Str, percent: Value, text: Str }) },
    ({ props }) => (
      <div className="spot"><b>{number(props.percent)}%</b><div><p className="k">{text(props.label)}</p><p>{text(props.text)}</p></div></div>
    )),

  createComponentImplementation(
    { name: 'Versus', schema: z.object({ firstLabel: Str, firstPercent: Value, secondLabel: Str, secondPercent: Value, text: Str }) },
    ({ props }) => (
      <div className="versus">
        <div><b>{number(props.firstPercent)}%</b><span>{text(props.firstLabel)}</span></div>
        <em>vs</em>
        <div><b>{number(props.secondPercent)}%</b><span>{text(props.secondLabel)}</span></div>
        <p>{text(props.text)}</p>
      </div>
    )),

  createComponentImplementation(
    { name: 'RecapLine', schema: z.object({ kicker: Str, leader: Str, share: Str, percent: Value.optional(), comment: Str.optional() }) },
    ({ props }) => (
      <div className="recapline">
        <p className="k">{text(props.kicker)}</p>
        <strong dir="auto">{text(props.leader)}</strong><b>{text(props.share)}</b>
        {props.percent !== undefined && <div className="track" aria-hidden="true"><i style={{ width: number(props.percent) + '%' }} /></div>}
        {text(props.comment) && <p dir="auto">{text(props.comment)}</p>}
      </div>
    )),

  createComponentImplementation(
    { name: 'NowPanel', schema: z.object({ number: z.number().int(), total: z.number().int(), title: Str, children: ChildList, actions: ChildList }) },
    ({ props, buildChild }) => (
      <NowPanel number={props.number} total={props.total} title={text(props.title)}
        body={draw(props.children, buildChild)} actions={draw(props.actions, buildChild)} />
    )),

  createComponentImplementation({ name: 'Invoice', schema: z.object({ invoice: Value }) }, ({ props }) => {
    const invoice = props.invoice as Invoice | undefined
    if (!invoice) return null
    const lines = list<Invoice['lines'][number]>(invoice.lines)
    return (
      <div className="card tile">
        <p className="k">Invoice · {invoice.month} · demo data</p>
        {lines.map((line, i) => (
          <div className={'line' + (invoice.extraCharge && i === lines.length - 1 ? ' extra' : '')} key={i}>
            <span>{line.item}</span><b>{line.amount} MAD</b>
          </div>
        ))}
        <div className="line"><b>Total</b><b>{invoice.total} MAD</b></div>
        <p className="note">
          {invoice.reason}{invoice.previousTotal != null && ` Previous month: ${invoice.previousTotal} MAD.`}
        </p>
        <p className="note">{invoice.paid ? <Marked text="✓ Paid" size={14} /> : `Not paid yet · demo wallet ${invoice.wallet} MAD`}</p>
      </div>
    )
  }),

  createComponentImplementation(
    { name: 'Person', schema: z.object({ name: Str, role: Str, bio: Str.optional(), photo: z.string().optional() }) },
    ({ props }) => {
      const name = text(props.name)
      const initials = name.startsWith('[') ? '?' : name.split(/\s+/).map(w => w[0]).slice(0, 2).join('')
      const photo = typeof props.photo === 'string' && /^\/(?!\/)/.test(props.photo) ? props.photo : null
      return (
        <div className="sub">
          <div className="person">
            {photo ? <img src={photo} alt="" /> : <span className="avatar" aria-hidden="true">{initials}</span>}
            <div><h2>{name}</h2><p className="note">{text(props.role)}</p></div>
          </div>
          <p className={text(props.bio) ? '' : 'note'}>{text(props.bio) || 'Bio coming soon.'}</p>
        </div>
      )
    }),

  createComponentImplementation({ name: 'AgentCard', schema: z.object({ name: Str, description: Str, skills: Value }) },
    ({ props }) => (
      <div className="card tile">
        <p className="k">The agent’s card</p>
        <p><b>{text(props.name)}</b> · {text(props.description)}</p>
        {list(props.skills).map((skill, i) => <p key={i}><code>{text(skill)}</code></p>)}
      </div>
    )),

  createComponentImplementation({ name: 'TaskStates', schema: z.object({ states: Value }) }, ({ props }) => (
    <ol className="states">
      {list<{ state: string; text: string; ms: number }>(props.states).map((s, i) => (
        <li key={i} className={s.state} style={{ animationDelay: i * 0.3 + 's' }}>
          <code>{s.state}</code><span className="ms">{s.ms} ms</span>
          {s.text && <p>{s.text}</p>}
        </li>
      ))}
    </ol>
  )),

  createComponentImplementation({ name: 'Receipt', schema: z.object({ entries: Value }) }, ({ props }) => (
    <div className="card tile">
      <p><b>What the partner handed back</b></p>
      <dl className="receipt">
        {list<{ key: string; value: string }>(props.entries).map(e => (
          <div key={e.key} style={{ display: 'contents' }}><dt>{e.key}</dt><dd>{e.value}</dd></div>
        ))}
      </dl>
    </div>
  )),

  createComponentImplementation({ name: 'Wire', schema: z.object({ title: Str, messages: Value }) }, ({ props }) => {
    const messages = list<Wire>(props.messages)
    return (
      <details className="log">
        <summary>{text(props.title)} ({messages.length})</summary>
        {messages.map((w, i) => (
          <div key={i}>
            <p className="k">{w.dir === 'sent' ? '→ Our agent sends' : '← Partner answers'} · {w.label}</p>
            {w.body && <pre className="wire">{pretty(w.body)}</pre>}
          </div>
        ))}
      </details>
    )
  }),

  createComponentImplementation({ name: 'Trace', schema: z.object({ steps: Value }) }, ({ props }) => (
    <ol className="pipeline">
      {list<Step>(props.steps).map((s, i) => (
        <li key={i} className={'node' + (s.ok ? '' : ' refused')} style={{ animationDelay: i * 0.1 + 's' }}>
          <span className="n">{i + 1}</span>
          <div>
            <p className="k">{s.service} · {s.ms < 1000 ? s.ms + ' ms' : (s.ms / 1000).toFixed(1) + ' s'}</p>
            <p><b>{s.kind === 'guard' ? 'Front guard: ' + s.output : s.kind === 'model' ? 'The model ' + s.output : s.kind === 'app' ? 'The app ' + s.output : s.name === 'show_ui' ? 'Checks the screen against the catalog' : s.name + '()'}</b>{!s.ok && ' · refused'}</p>
            {s.kind === 'tool' && s.input && s.input !== '{}' && <details><summary>What the agent sent</summary><pre>{pretty(s.input)}</pre></details>}
            {s.kind === 'tool' && s.output && <details><summary>What came back</summary><pre>{pretty(s.output)}</pre></details>}
          </div>
        </li>
      ))}
    </ol>
  )),

  createComponentImplementation(
    { name: 'Weather', schema: z.object({ city: Str, now: Value, days: Value, eventDay: Value.optional(), tip: Str }) },
    ({ props }) => (
      <Weather city={text(props.city)} now={props.now as never} days={list(props.days)}
        eventDay={(props.eventDay || undefined) as never} tip={text(props.tip)} />
    )),

  createComponentImplementation(
    {
      name: 'TalkSlot',
      schema: z.object({
        title: Str, speakers: Str, date: z.string(), time: z.string().optional(), room: z.string().optional(),
        talkId: z.string().optional(), going: z.boolean().optional(), calendarUrl: z.string().optional(), action: Action.optional(),
      }),
    },
    ({ props }) => (
      <TalkSlot title={text(props.title)} speakers={text(props.speakers)} date={String(props.date)}
        time={props.time ? String(props.time) : undefined} room={props.room ? String(props.room) : undefined}
        going={props.going === true}
        calendarUrl={typeof props.calendarUrl === 'string' && /^\/api\/talks\/[a-z0-9-]+\.ics$/.test(props.calendarUrl) ? props.calendarUrl : undefined}
        onAdd={props.action ? () => props.action?.() : undefined} />
    )),

  createComponentImplementation(
    { name: 'ProgrammeItem', schema: z.object({ time: z.string(), title: Str, detail: Str.optional(), tag: z.string(), seatsLeft: z.number().int().optional(), action: Action.optional() }) },
    ({ props }) => (
      <ProgrammeItem time={String(props.time)} title={text(props.title)} detail={text(props.detail) || undefined} tag={String(props.tag)}
        seatsLeft={typeof props.seatsLeft === 'number' ? props.seatsLeft : undefined} onReserve={props.action ? () => props.action?.() : undefined} />
    )),

  // the form posts to the programme service itself: what is typed in it never travels as an A2UI action
  createComponentImplementation(
    { name: 'ReserveForm', schema: z.object({ sessionId: z.string().regex(/^[a-z0-9-]{1,40}$/), title: Str, when: z.string(), room: z.string(), seatsLeft: z.number().int() }) },
    ({ props }) => (
      <ReserveStart sessionId={props.sessionId} title={text(props.title)} time={String(props.when)} room={String(props.room)} seatsLeft={props.seatsLeft} />
    )),

  // like the reservation: what is typed for these goes to the server itself, never as an A2UI action
  createComponentImplementation(
    { name: 'MeetingForm', schema: z.object({ topic: z.enum(['business', 'jobs', 'partnership', 'other']) }) },
    ({ props }) => <MeetingStart topic={props.topic} />),

  createComponentImplementation(
    { name: 'CvForm', schema: z.object({ fileName: z.string().max(100), message: z.string().max(500).optional(), path: z.enum(['student', 'junior', 'experienced']).optional() }) },
    ({ props }) => <CvStart fileName={props.fileName} message={props.message} path={props.path} />),

  createComponentImplementation({ name: 'StatStrip', schema: z.object({ stats: Value }) }, ({ props }) => (
    <div className="stats">
      {list<{ value: string; label: string }>(props.stats).map((stat, i) => (
        <div key={i}><b>{text(stat.value)}</b><span>{text(stat.label)}</span></div>
      ))}
    </div>
  )),

  createComponentImplementation({ name: 'ShareBars', schema: z.object({ title: Str.optional(), shares: Value }) }, ({ props }) => {
    const shares = list<{ label: string; percent: number }>(props.shares)
    const top = Math.max(1, ...shares.map(x => number(x.percent)))
    return (
      <div className="shares">
        {text(props.title) && <p className="sub">{text(props.title)}</p>}
        {shares.map((x, i) => (
          <div className="share" key={i}>
            <span>{text(x.label)}</span><b>{number(x.percent)}%</b>
            <i aria-hidden="true"><u style={{ width: (number(x.percent) / top) * 100 + '%' }} /></i>
          </div>
        ))}
      </div>
    )
  }),

  createComponentImplementation({ name: 'Facts', schema: z.object({ facts: Value }) }, ({ props }) => (
    <dl className="facts">
      {list<{ label: string; value: string }>(props.facts).map((fact, i) => (
        <div key={i}><dt>{text(fact.label)}</dt><dd dir="auto">{text(fact.value)}</dd></div>
      ))}
    </dl>
  )),

  createComponentImplementation(
    {
      name: 'TimelineItem',
      schema: z.object({ number: Str, title: Str, takeaway: Str.optional(), highlight: z.boolean().optional(), current: z.boolean().optional(), action: Action }),
    },
    ({ props }) => (
      <button type="button" className={'tl' + (props.highlight ? ' hi' : '') + (props.current ? ' now' : '')} onClick={() => props.action?.()}>
        <span className="num">{text(props.number)}</span>
        <span><b>{text(props.title)}</b>{text(props.takeaway) && <small>{text(props.takeaway)}</small>}
          {props.current && <em>On screen now</em>}</span>
      </button>
    )),

  // the demo store: the pictures are the app's own, named by the server
  container('Shelf', 'shelf'),
  createComponentImplementation(
    { name: 'Product', schema: z.object({ productId: z.string().regex(/^[a-z0-9-]{1,40}$/), name: Str, blurb: Str.optional(), price: z.number().int(), art: z.enum(ART), inCart: z.number().int().optional(), action: Action }) },
    ({ props }) => (
      <div className="product">
        <ShopArt art={props.art} />
        <p className="pname" dir="auto">{text(props.name)}</p>
        {text(props.blurb) && <p className="pblurb" dir="auto">{text(props.blurb)}</p>}
        <div className="pbuy">
          <b>{props.price} <small>credits</small></b>
          <button type="button" className="p" onClick={() => props.action?.()}>
            <NamedIcon name="plus" size={14} />{number(props.inCart) > 0 ? `Add · ${number(props.inCart)} in cart` : 'Add'}</button>
        </div>
      </div>
    )),
  createComponentImplementation(
    { name: 'CartLine', schema: z.object({ name: Str, art: z.enum(ART), qty: z.number().int(), subtotal: z.number().int(), less: Action.optional(), more: Action.optional() }) },
    ({ props }) => (
      <div className="cartline">
        <ShopArt art={props.art} size={48} />
        <p dir="auto"><b>{text(props.name)}</b><small>{props.subtotal} credits</small></p>
        <div className="qty">
          <button type="button" aria-label="One less" disabled={!props.less} onClick={() => props.less?.()}><NamedIcon name="minus" /></button>
          <span aria-live="polite">{props.qty}</span>
          <button type="button" aria-label="One more" disabled={!props.more} onClick={() => props.more?.()}><NamedIcon name="plus" /></button>
        </div>
      </div>
    )),
  createComponentImplementation({ name: 'OrderTrack', schema: z.object({ steps: Value }) }, ({ props }) => {
    const steps = list<{ label: string; time: string; done: boolean }>(props.steps)
    const last = steps.map(s => s.done).lastIndexOf(true)
    return (
      <ol className="ordertrack">
        {steps.map((s, i) => (
          <li key={i} className={(s.done ? 'done' : '') + (i === last ? ' now' : '')}>
            <span dir="auto">{text(s.label)}</span>{s.time && <small>{s.time}</small>}
          </li>
        ))}
      </ol>
    )
  }),

  createComponentImplementation({ name: 'McpExplorer', schema: z.object({}) }, () => <McpExplorer />),
]

export const catalog = new Catalog(CATALOG_ID, '1.0', components, [])

// The big screen's own catalog: a few of the same components, two made for slides, and nothing to tap.
export const STAGE_CATALOG_ID = 'urn:demo-conf:a2ui:catalog:stage:v1'

const SHARED = ['Kicker', 'Heading', 'Headline', 'Note', 'Provocation', 'ResultChart', 'Spotlight', 'Versus', 'RecapLine']

const stageComponents = [
  container('Column', 'gen resultview fromui'),
  ...components.filter(c => SHARED.includes(c.name)),
  // on a slide a paragraph is the comment beside the chart
  words('Text', t => <p className="insight" dir="auto">{t}</p>),
  container('RecapBoard', 'gen recapboard'),
  container('TallyBoard', 'gen tallyboard'),
  createComponentImplementation({ name: 'LiveCount', schema: z.object({ total: Value }) }, ({ props }) => {
    const total = number(props.total)
    return (
      <p className="count" aria-live="polite">
        <span className="dot" aria-hidden="true" /><b key={total}>{total}</b>{total === 1 ? ' vote' : ' votes'} in · voting is open
      </p>
    )
  }),
  words('Quote', t => <blockquote className="quote" dir="auto">“{t}”</blockquote>),
  createComponentImplementation({ name: 'Points', schema: z.object({ layout: z.enum(['cards', 'steps', 'contrast']), points: Value }) },
    ({ props }) => (
      <ol className={'points ' + props.layout}>
        {list<{ title: string; text: string }>(props.points).map((p, i) => (
          <li key={i}><b aria-hidden="true">{i + 1}</b><p>{p.text}</p><small>{p.title}</small></li>
        ))}
      </ol>
    )),
]

export const stageCatalog = new Catalog(STAGE_CATALOG_ID, '1.0', stageComponents, [])
