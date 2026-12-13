// A small MCP client for the browser (Streamable HTTP, JSON replies). Every message that goes over
// the wire is handed to `log`, so the explorer can show exactly what was sent and what came back.

export type McpTool = {
  name: string
  title?: string
  description?: string
  inputSchema: { properties?: Record<string, { type?: string; enum?: string[] }>; required?: string[] }
  annotations?: { readOnlyHint?: boolean }
}
export type McpResult = { content?: { type: string; text?: string }[]; isError?: boolean }
export type Wire = { dir: 'sent' | 'received'; label: string; body: unknown }

const PROTOCOL = '2025-06-18'

export function mcpClient(log: (w: Wire) => void) {
  let id = 0
  let version = ''

  async function post(message: { method: string; params?: unknown; id?: number }) {
    const body = { jsonrpc: '2.0', ...message }
    log({ dir: 'sent', label: message.method, body })
    const response = await fetch('/mcp', {
      method: 'POST',
      credentials: 'same-origin', // under the event lock, the phone's pass is what gets it in
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json, text/event-stream',
        ...(version && { 'MCP-Protocol-Version': version }),
      },
      body: JSON.stringify(body),
    })
    const raw = await response.text()
    let reply: { result?: unknown; error?: { message?: string; data?: unknown } } | null = null
    try {
      reply = raw ? JSON.parse(raw) : null
    } catch {
      // not JSON: handled by the status check below
    }
    log({ dir: 'received', label: 'HTTP ' + response.status, body: reply ?? raw })
    if (reply?.error) {
      // the detail names what was wrong; the SDK's headline does not always
      const { data, message: headline } = reply.error
      throw new Error(typeof data === 'string' ? data : (headline ?? 'The server refused.'))
    }
    if (!response.ok) throw new Error('The server answered HTTP ' + response.status)
    return reply?.result
  }

  const request = <T,>(method: string, params: unknown = {}) => post({ id: ++id, method, params }) as Promise<T>

  return {
    async connect() {
      version = ''
      const info = await request<{ protocolVersion: string; serverInfo: { name: string; version: string } }>('initialize', {
        protocolVersion: PROTOCOL,
        capabilities: {},
        clientInfo: { name: 'phone-explorer', version: '0.1.0' },
      })
      version = info.protocolVersion
      await post({ method: 'notifications/initialized' })
      const { tools } = await request<{ tools: McpTool[] }>('tools/list')
      return { info, tools }
    },
    call: (name: string, args: Record<string, unknown>) => request<McpResult>('tools/call', { name, arguments: args }),
  }
}
