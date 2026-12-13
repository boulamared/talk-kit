import { useEffect, useState } from 'react'
import { checkAccess, enterCodeFromAddress, isSpeakerView, unlockScreen } from './access'
import { api, type Access, type Poll, type Snapshot } from './api'
import { Chat } from './Chat'
import { Door } from './Door'
import { ScreenView } from './ScreenView'
import { Speaker } from './Speaker'
import { Stage } from './Stage'
import { FleetScreen } from './FleetScreen'

export function App() {
  const [hash, setHash] = useState(window.location.hash)
  const [boot, setBoot] = useState<{ agent: boolean; hosted: boolean; polls: Poll[] } | null>(null)
  const [live, setLive] = useState<Snapshot | null>(null)
  const [error, setError] = useState('')
  /** Set while the event lock keeps this device out. */
  const [shut, setShut] = useState<Access | null>(null)
  const [refusal, setRefusal] = useState('')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const change = () => {
      // a code scanned while the page is already open only changes the address, so nothing reloads
      if (window.location.hash.startsWith('#join=')) setAttempt(n => n + 1)
      setHash(window.location.hash)
    }
    window.addEventListener('hashchange', change)
    return () => window.removeEventListener('hashchange', change)
  }, [])

  useEffect(() => {
    let source: EventSource | undefined
    let stopped = false
    let retry: number | undefined
    let heard = Date.now()
    const again = (after: number) => {
      source?.close()
      source = undefined
      window.clearTimeout(retry)
      if (!stopped) retry = window.setTimeout(start, after)
    }
    const listen = () => {
      source?.close()
      heard = Date.now()
      source = new EventSource('/api/stream')
      source.addEventListener('ping', () => { heard = Date.now() })
      // the doors closed or the code changed: ask again whether this device may stay
      source.addEventListener('locked', () => again(0))
      source.addEventListener('snapshot', e => {
        heard = Date.now()
        setLive(JSON.parse((e as MessageEvent).data))
      })
    }
    // the server pings every 5 s; silence means a dead connection, even when the browser reports no error
    const watchdog = window.setInterval(() => { if (source && Date.now() - heard > 15_000) again(0) }, 3000)
    const start = async () => {
      try {
        const entered = enterCodeFromAddress()
        if (entered) {
          setHash(window.location.hash)
          setRefusal(await entered)
        }
        let access = await checkAccess()
        // a speaker's screen that already knows the key renews its own pass
        const key = sessionStorage.getItem('speakerKey')
        if (!access.admitted && key && isSpeakerView(window.location.hash))
          access = await unlockScreen(key).catch(() => access)
        if (stopped) return
        if (!access.admitted) {
          setShut(access)
          setLive(null)
          // a whole room may be waiting on one address, so ask now and then, not all at the same moment
          again(7000 + Math.random() * 3000)
          return
        }
        // first call sets the anonymous session cookie that every other call needs
        const { agent, hosted } = await api<{ agent: boolean; hosted: boolean }>('/session')
        const polls = await api<Poll[]>('/polls')
        if (stopped) return
        setShut(null)
        setRefusal('')
        setBoot({ agent, hosted, polls })
        setError('')
        listen()
      } catch (e) {
        setError((e as Error).message)
        again(3000)
      }
    }
    void start()
    return () => { stopped = true; source?.close(); window.clearTimeout(retry); window.clearInterval(watchdog) }
  }, [attempt])

  const view = () => {
    if (!boot) return null
    if (hash === '#slides') return <Stage polls={boot.polls} live={live} />
    if (hash === '#fleet') return <FleetScreen />
    if (hash === '#screen') return <ScreenView polls={boot.polls} live={live} />
    if (hash === '#speaker') return <Speaker polls={boot.polls} live={live} />
    return <Chat agent={boot.agent} hosted={boot.hosted} live={live} />
  }

  return (
    <>
      {shut ? <Door key={isSpeakerView(hash) ? 'speaker' : 'audience'} access={shut} speakerView={isSpeakerView(hash)} refusal={refusal} onTry={() => setAttempt(n => n + 1)} />
        : !boot && <main><p className="note">{error ? 'Connecting…' : 'Loading…'}</p></main>}
      {/* kept alive behind a closed door, so a chat is still there when the doors reopen */}
      <div hidden={!!shut}>{view()}</div>
    </>
  )
}
