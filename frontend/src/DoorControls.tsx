// The speaker's hold on the event lock: open the doors, close them, or change the code.
import { useState } from 'react'
import { showCode } from './access'
import { api, type DoorState } from './api'
import { speakerHeaders } from './deck/slides'

export function DoorControls({ door, speakerKey }: { door: DoorState; speakerKey: string }) {
  const [asking, setAsking] = useState(false)
  const [error, setError] = useState('')
  const send = (path: string, body: unknown) => api(path, body, speakerHeaders(speakerKey))
    .then(() => setError(''), e => setError(e.message))

  return (
    <div className="card">
      <p className="k">Event lock</p>
      <h2>{door.open ? 'The doors are open' : 'The doors are closed'}</h2>
      <p className="note">{door.open ? 'Anyone with the code can use the app.'
        : 'Only your screens work. People who scan now get in when you open.'}
        {door.code && <> Code: <b>{showCode(door.code)}</b></>}</p>
      <div className="row">
        <button className={door.open ? '' : 'p'} onClick={() => send('/speaker/door', { open: !door.open })}>
          {door.open ? 'Close the doors' : 'Open the doors'}
        </button>
        {asking ? (
          <>
            <button className="p" onClick={() => { setAsking(false); void send('/speaker/door/code', {}) }}>Yes, new code</button>
            <button onClick={() => setAsking(false)}>Keep this one</button>
          </>
        ) : <button onClick={() => setAsking(true)}>New code…</button>}
      </div>
      {asking && <p className="note">Everyone in the room would have to scan again.</p>}
      {error && <p className="error">{error}</p>}
    </div>
  )
}
