#!/usr/bin/env node
// Simulates the room: N phones join, keep the live stream open, vote when the speaker opens a poll, ask a question,
// and some of them chat with the companion. Run it against a LOCAL server started with AGENT_PROVIDER=mock (see
// scripts/load-server.sh), never against the live site.
//
//   node scripts/load-test.mjs --users 150 --chatters 40 --base http://127.0.0.1:8090 --key load-test-only
const args = Object.fromEntries(process.argv.slice(2).reduce((acc, a, i, all) =>
  a.startsWith('--') ? [...acc, [a.slice(2), all[i + 1]?.startsWith('--') || all[i + 1] === undefined ? 'true' : all[i + 1]]] : acc, []))
const BASE = args.base ?? 'http://127.0.0.1:8090'
const USERS = +(args.users ?? 150)
const CHATTERS = Math.min(USERS, +(args.chatters ?? Math.round(USERS / 4)))
const KEY = args.key ?? 'load-test-only'
const POLL = args.poll ?? 'e1'
const RAMP_MS = +(args.ramp ?? 10000)

if (!/^http:\/\/(127\.0\.0\.1|localhost)/.test(BASE) && args.remote !== 'true') {
  console.error(`Refusing to load-test ${BASE}: only a local server, unless you pass --remote true.`)
  process.exit(1)
}

const stats = {}
function record(name, ms, ok) {
  const s = (stats[name] ??= { ms: [], fail: 0 })
  if (ok) s.ms.push(ms); else s.fail++
}
async function timed(name, fn) {
  const t = performance.now()
  try { const r = await fn(); record(name, performance.now() - t, true); return r }
  catch (e) { record(name, performance.now() - t, false); errors.push(`${name}: ${e.message}`); return null }
}
const errors = []
// the server turns away near-duplicates, so each phone asks something different
const WORDS = ['agile', 'teams', 'Engelbart', 'mouse', 'demo', 'Morocco', 'design', 'screens', 'agents', 'trust',
  'speed', 'meetings', 'clients', 'budget', 'scrum', 'kanban', 'juniors', 'tools', 'future', 'privacy']
function question(i) {
  const pick = n => WORDS[(i * 7 + n * 13 + Math.floor(Math.random() * 1000)) % WORDS.length]
  return `How do ${pick(1)} and ${pick(2)} change ${pick(3)} for ${pick(4)}? (#${i}-${Math.random().toString(36).slice(2, 7)})`
}
const sleep = ms => new Promise(r => setTimeout(r, ms))

class Phone {
  constructor(i) { this.i = i; this.cookie = '' }
  async req(path, { method = 'GET', body, raw = false } = {}) {
    const res = await fetch(BASE + path, {
      method, headers: { 'Content-Type': 'application/json', 'X-AEM': '1', Cookie: this.cookie },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    const set = res.headers.getSetCookie?.() ?? []
    if (set.length) this.cookie = [...new Map([...this.cookie.split('; ').filter(Boolean), ...set.map(c => c.split(';')[0])]
      .map(c => [c.split('=')[0], c])).values()].join('; ')
    if (!res.ok) throw new Error(`${method} ${path} -> ${res.status} ${(await res.text()).slice(0, 120)}`)
    return raw ? res : res.json()
  }
  async join() {
    await this.req('/api/session')
    await this.req('/api/state')
    await this.req('/api/polls')
  }
  // keeps the SSE stream open like a phone does, and counts the events it receives
  listen(signal) {
    this.events = 0
    fetch(BASE + '/api/stream', { headers: { Cookie: this.cookie }, signal }).then(async res => {
      if (!res.ok) { record('stream open', 0, false); errors.push(`stream -> ${res.status}`); return }
      record('stream open', 0, true)
      for await (const chunk of res.body) this.events += (new TextDecoder().decode(chunk).match(/\n\n/g) ?? []).length
    }).catch(e => { if (e.name !== 'AbortError') errors.push(`stream: ${e.message}`) })
  }
  async vote() {
    const offer = await timed('vote propose', () => this.req('/api/propose/vote', { method: 'POST', body: { option: 1 + this.i % 3 } }))
    if (offer) await timed('vote confirm', () => this.req(`/api/confirm/${offer.id}`, { method: 'POST' }))
  }
  async ask() {
    const offer = await timed('question propose', () => this.req('/api/propose/question', { method: 'POST', body: { text: question(this.i) } }))
    if (offer) await timed('question confirm', () => this.req(`/api/confirm/${offer.id}`, { method: 'POST' }))
  }
  async chat() {
    await timed('chat (full turn)', async () => {
      const res = await this.req('/api/chat', { method: 'POST', body: { message: 'What is this talk about?', lang: 'en' }, raw: true })
      const text = await res.text()
      if (/event:\s*error/.test(text)) throw new Error(text.match(/data:(.*)/g)?.at(-1)?.slice(0, 120) ?? 'error event')
    })
  }
}

const stage = new Phone(-1)
async function speaker(path, body) {
  if (!stage.cookie) await stage.req('/api/session')
  const res = await fetch(BASE + '/api/speaker' + path, {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AEM': '1', 'X-Speaker-Key': KEY, Cookie: stage.cookie }, body: JSON.stringify(body),
  })
  if (!res.ok) throw new Error(`speaker ${path} -> ${res.status}`)
}

function report(wall) {
  const pct = (a, p) => a.length ? a[Math.min(a.length - 1, Math.floor(a.length * p))] : NaN
  console.log(`\n${USERS} phones, ${CHATTERS} chatting, ${(wall / 1000).toFixed(1)} s in all\n`)
  console.log('step'.padEnd(20), 'ok'.padStart(5), 'fail'.padStart(5), 'p50 ms'.padStart(8), 'p95 ms'.padStart(8), 'max ms'.padStart(8))
  for (const [name, s] of Object.entries(stats)) {
    const a = s.ms.sort((x, y) => x - y)
    const f = v => Number.isNaN(v) ? '-' : Math.round(v).toString()
    console.log(name.padEnd(20), String(a.length).padStart(5), String(s.fail).padStart(5),
      f(pct(a, .5)).padStart(8), f(pct(a, .95)).padStart(8), f(a.at(-1) ?? NaN).padStart(8))
  }
  if (errors.length) {
    const grouped = Object.entries(errors.reduce((m, e) => (m[e] = (m[e] ?? 0) + 1, m), {})).sort((a, b) => b[1] - a[1])
    console.log('\nerrors:'); for (const [e, n] of grouped.slice(0, 12)) console.log(`  ${n}× ${e}`)
  }
}

const started = performance.now()
const phones = Array.from({ length: USERS }, (_, i) => new Phone(i))
const streams = new AbortController()

console.log(`Joining ${USERS} phones over ${RAMP_MS / 1000} s…`)
await Promise.all(phones.map(async (p, i) => {
  await sleep((RAMP_MS * i) / USERS)
  await timed('join', () => p.join())
  p.listen(streams.signal)
}))

console.log(`Opening poll ${POLL}; everyone votes within 15 s…`)
await speaker('/reset', { pollId: POLL }).catch(() => {})
await speaker('/poll', { pollId: POLL, open: true })
await Promise.all(phones.map(async p => { await sleep(Math.random() * 15000); await p.vote() }))
await speaker('/poll', { pollId: POLL, open: false })

console.log(`Questions from everyone, ${CHATTERS} chats with the companion at once…`)
await Promise.all([
  ...phones.map(async p => { await sleep(Math.random() * 5000); await p.ask() }),
  ...phones.slice(0, CHATTERS).map(async p => { await sleep(Math.random() * 3000); await p.chat() }),
])

await sleep(1000)
const heard = phones.filter(p => p.events > 0).length
streams.abort()
report(performance.now() - started)
console.log(`\nlive stream: ${heard}/${USERS} phones received updates`)
process.exit(0)
