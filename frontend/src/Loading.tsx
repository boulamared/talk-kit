// What the phone shows while an answer is on its way: the agent's thinking dots with what it is doing, and a
// placeholder shaped like the card that is coming, when the tool it called tells us which card that is.

export type Shape = 'list' | 'chart' | 'weather' | 'card' | 'board' | 'facts'

/** Each tool the agent can call: what to say while it works, and the card it will draw. */
const TOOLS: Record<string, [string, Shape | null]> = {
  show_programme: ['Getting the programme', 'list'],
  reserve_workshop: ['Opening the reservation', 'card'],
  show_weather: ['Checking the weather', 'weather'],
  show_talks: ['Finding the talks', 'list'],
  show_speakers: ['Finding the speakers', 'list'],
  show_report: ['Getting the report', 'list'],
  show_menu: ['Gathering what I can do', 'list'],
  results: ['Reading the votes', 'chart'],
  current_poll: ['Reading the vote', 'chart'],
  explain_invoice: ['Reading your invoice', 'facts'],
  propose_vote: ['Preparing your vote', 'card'],
  propose_question: ['Preparing your question', 'card'],
  propose_payment: ['Preparing the payment', 'facts'],
  propose_application: ['Preparing your application', 'card'],
  propose_sign_up: ['Preparing your sign-up', 'card'],
  ask_partner_to_dispute: ['Asking the partner agent', 'facts'],
  show_ui: ['Designing your screen', 'card'],
  company_info: ['Looking at Acme', 'card'],
  search_company: ['Searching Acme', 'card'],
  join_company: ['Opening the jobs', 'card'],
  contact_company: ['Finding the right contact', 'card'],
  show_current_slide: ['Reading the slide', 'card'],
  get_topic: ['Reading the slide', null],
  catch_me_up: ['Catching up on the talk', 'card'],
  play_tic_tac_toe: ['Setting up the board', 'board'],
  dev_humour: ['Finding a good one', null],
  show_my_trace: ['Retracing my steps', 'card'],
}

export const toolLabel = (tool: string) => TOOLS[tool]?.[0] ?? 'Working on it'
export const toolShape = (tool: string) => TOOLS[tool]?.[1] ?? null

/** The card a button opens, when we know it, for a slow answer from the server. */
const ACTIONS: Record<string, Shape> = {
  menu: 'list', programme: 'list', calendar: 'list', results: 'chart', weather: 'weather',
  invoice: 'facts', dispute: 'facts', pay: 'facts', game: 'board', ttt_new: 'board',
}
export const actionShape = (action: string): Shape => ACTIONS[action] ?? 'card'

/** The agent at work: three dots and, once it calls a tool, what it is doing. */
export function Thinking({ label }: { label?: string }) {
  return (
    <span className="thinking" role="status">
      <span className="dots" aria-hidden="true"><i /><i /><i /></span>
      <span className="what">{label ?? 'Thinking'}…</span>
    </span>
  )
}

/** Something is being made: a turning ring and what is on its way. Larger on the big screen (see styles). */
export function Loader({ label }: { label: string }) {
  return (
    <span className="loader" role="status">
      <span className="ring" aria-hidden="true" />
      <span dir="auto">{label}</span>
    </span>
  )
}

/** A grey placeholder in the shape of the card that is coming. */
export function Skeleton({ shape }: { shape: Shape }) {
  return (
    <div className="skeleton surface" aria-hidden="true">
      <i className="bar w40 sm" />
      <i className="bar w70 lg" />
      {shape === 'list' && [0, 1, 2].map(n => (
        <div key={n} className="srow"><i className="sq" /><div><i className="bar w60" /><i className="bar w40 sm" /></div></div>
      ))}
      {shape === 'chart' && [80, 55, 30].map(w => <i key={w} className="bar thick" style={{ width: w + '%' }} />)}
      {shape === 'weather' && <>
        <div className="srow"><i className="circle" /><i className="bar w30 lg" /></div>
        <div className="tiles">{[0, 1, 2, 3, 4].map(n => <i key={n} />)}</div>
      </>}
      {shape === 'facts' && [0, 1, 2, 3].map(n => <div key={n} className="fact"><i className="bar w30" /><i className="bar w50" /></div>)}
      {shape === 'board' && <div className="sboard">{Array.from({ length: 9 }, (_, n) => <i key={n} />)}</div>}
      {shape === 'card' && <><i className="bar w90" /><i className="bar w60" /><i className="pill" /></>}
    </div>
  )
}
