// Connects this phone to the talk's MCP server and lets people list and call its tools. The phone is a
// real MCP client: there is no model in between, and the messages shown are the ones really exchanged.
import { useEffect, useRef, useState } from 'react'
import { checkAccess } from '../access'
import { mcpClient, type McpResult, type McpTool, type Wire } from './mcpClient'

const pretty = (value: unknown) => {
  try {
    return JSON.stringify(typeof value === 'string' ? JSON.parse(value) : value, null, 2)
  } catch {
    return String(value)
  }
}

type Outcome = { ok: boolean; text: string }
const outcomeOf = (r: McpResult): Outcome => ({ ok: !r.isError, text: (r.content ?? []).map(c => c.text ?? '').join('\n') })

function Tool({ tool, busy, outcome, onCall }: {
  tool: McpTool; busy: boolean; outcome?: Outcome; onCall: (args: Record<string, string>) => void
}) {
  const params = Object.entries(tool.inputSchema.properties ?? {})
  const required = tool.inputSchema.required ?? []
  const [args, setArgs] = useState<Record<string, string>>(() =>
    Object.fromEntries(params.filter(([name, p]) => required.includes(name) && p.enum).map(([name, p]) => [name, p.enum![0]])))
  return (
    <li className="card tool">
      <p><code>{tool.name}</code>{tool.annotations?.readOnlyHint && <span className="badge">read-only</span>}</p>
      <p className="note">{tool.description}</p>
      <div className="row">
        {params.map(([name, p]) => (
          <label key={name}>{name}
            {p.enum ? (
              <select value={args[name] ?? ''} onChange={e => setArgs({ ...args, [name]: e.target.value })}>
                {!required.includes(name) && <option value="">{name === 'poll_id' ? 'on screen now' : 'default'}</option>}
                {p.enum.map(v => <option key={v}>{v}</option>)}
              </select>
            ) : (
              <input value={args[name] ?? ''} maxLength={40} onChange={e => setArgs({ ...args, [name]: e.target.value })} />
            )}
          </label>
        ))}
        <button className="p" disabled={busy} onClick={() => onCall(Object.fromEntries(Object.entries(args).filter(([, v]) => v)))}>
          Call
        </button>
      </div>
      {outcome && <pre className={outcome.ok ? 'wire' : 'wire bad'} aria-live="polite">{pretty(outcome.text)}</pre>}
    </li>
  )
}

export function McpExplorer() {
  const [wire, setWire] = useState<Wire[]>([])
  const [server, setServer] = useState('')
  const [tools, setTools] = useState<McpTool[]>([])
  const [outcomes, setOutcomes] = useState<Record<string, Outcome>>({})
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const client = useRef(mcpClient(w => setWire(all => [...all.slice(-19), w])))
  const address = location.origin + '/mcp'
  const [locked, setLocked] = useState(false)
  useEffect(() => { checkAccess().then(a => setLocked(a.locked), () => {}) }, [])

  const connect = async () => {
    setBusy(true); setError(''); setWire([]); setOutcomes({})
    try {
      const { info, tools } = await client.current.connect()
      setServer(`${info.serverInfo.name} ${info.serverInfo.version} · protocol ${info.protocolVersion}`)
      setTools(tools)
    } catch (e) {
      setError((e as Error).message)
    }
    setBusy(false)
  }

  const call = async (name: string, args: Record<string, string>) => {
    setBusy(true)
    let outcome: Outcome
    try {
      outcome = outcomeOf(await client.current.call(name, args))
    } catch (e) {
      outcome = { ok: false, text: (e as Error).message }
    }
    setOutcomes(all => ({ ...all, [name]: outcome }))
    setBusy(false)
  }

  return (
    <div className="panel">
      <p className="k">MCP · Model Context Protocol</p>
      <h2>Plug into the services yourself</h2>
      <p className="note">
        MCP is a standard way for AI apps to find and call tools. Your phone connects straight to this talk's MCP server.
        No AI model is involved, and the invoices belong to a made-up customer.
      </p>
      <button className={server ? '' : 'p'} disabled={busy} onClick={connect}>{server ? 'Reconnect' : 'Connect'}</button>
      {error && <p className="error">{error}</p>}
      {server && (
        <>
          <p><b>Connected</b> to {server}</p>
          <h2>{tools.length} tools, discovered just now</h2>
          <ul className="tools">
            {tools.map(t => <Tool key={t.name} tool={t} busy={busy} outcome={outcomes[t.name]} onCall={args => void call(t.name, args)} />)}
          </ul>
          <div className="card">
            <h2>Try to pay</h2>
            <p className="note">This server offers no tool that pays or votes. Ask for one anyway.</p>
            <button disabled={busy} onClick={() => void call('pay_invoice', { invoice_id: '2026-10' })}>Call pay_invoice</button>
            {outcomes.pay_invoice && (
              <>
                <p><b>{outcomes.pay_invoice.ok ? 'The call was accepted.' : 'Refused by the server.'}</b></p>
                <pre className="wire bad">{outcomes.pay_invoice.text}</pre>
              </>
            )}
          </div>
        </>
      )}
      {wire.length > 0 && (
        <details className="log">
          <summary>See the messages on the wire ({wire.length})</summary>
          {wire.map((w, i) => (
            <div key={i}>
              <p className="k">{w.dir === 'sent' ? '→ Phone sends' : '← Server answers'} · {w.label}</p>
              {w.body !== '' && <pre className="wire">{pretty(w.body)}</pre>}
            </div>
          ))}
        </details>
      )}
      <p className="note">Have an MCP client on your laptop? Point it at <code className="addr">{address}</code>
        {locked && <> and send the event code from the big screen in an <code>X-AEM-Code</code> header</>}</p>
    </div>
  )
}
