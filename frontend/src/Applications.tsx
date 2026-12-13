// The speaker's side of the Careers and Events agents: who applied, with what, and how many people each talk has.
import { useCallback, useEffect, useState } from 'react'
import { api } from './api'
import { speakerHeaders } from './deck/slides'

type Entry = { id: string; path: string; message: string; fileName: string; size: number; at: number; expiresAt: number }
type Count = { talkId: string; title: string; people: number }

const kb = (n: number) => (n >= 1048576 ? (n / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.round(n / 1024)) + ' KB')
const day = (t: number) => new Date(t).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' })

export function Applications({ speakerKey }: { speakerKey: string }) {
  const [entries, setEntries] = useState<Entry[]>([])
  const [counts, setCounts] = useState<Count[]>([])
  const [error, setError] = useState('')
  const auth = speakerHeaders(speakerKey)

  const load = useCallback(async () => {
    try {
      setEntries(await api<Entry[]>('/speaker/applications', undefined, auth))
      setCounts(await api<Count[]>('/speaker/signups', undefined, auth))
      setError('')
    } catch (e) { setError((e as Error).message) }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [speakerKey])

  useEffect(() => {
    void load()
    const timer = window.setInterval(() => void load(), 15_000)
    return () => window.clearInterval(timer)
  }, [load])

  const download = async (entry: Entry) => {
    const response = await fetch(`/api/speaker/applications/${entry.id}/file`, { headers: auth })
    if (!response.ok) { setError('That file could not be downloaded.'); return }
    const url = URL.createObjectURL(await response.blob())
    const link = Object.assign(document.createElement('a'), { href: url, download: `${entry.id}-${entry.fileName}` })
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  }

  const remove = async (entry: Entry) => {
    if (!window.confirm(`Delete ${entry.fileName} for good?`)) return
    await api('/speaker/applications/' + entry.id + '/delete', {}, auth).catch(e => setError(e.message))
    void load()
  }

  return (
    <section className="inbox">
      <h2>Talk lists</h2>
      <div className="stats">
        {counts.map(c => <div key={c.talkId}><b>{c.people}</b><span dir="auto">{c.title}</span></div>)}
      </div>
      <p className="note">Only how many people. The Events agent keeps no names.</p>
      <h2>Applications</h2>
      {error && <p className="error">{error}</p>}
      {entries.length === 0 && <p className="note">No application yet.</p>}
      {entries.map(entry => (
        <div className="q application" key={entry.id}>
          <span dir="auto"><b>{entry.fileName}</b> · {kb(entry.size)} · {entry.id}<br />
            {entry.message}<br />
            <small className="note">{day(entry.at)}{entry.path ? ' · ' + entry.path : ''} · deleted on {day(entry.expiresAt)}</small></span>
          <button className="chip" onClick={() => void download(entry)}>Download</button>
          <button className="chip" onClick={() => void remove(entry)}>Delete</button>
        </div>
      ))}
      {entries.length > 0 && <p className="note">Files are for you only. Candidates were told that they stay on this server, are deleted after 30 days, and are not sent to Acme by this app.</p>}
    </section>
  )
}
