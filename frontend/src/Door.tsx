// What a device without a pass sees: where to find the code, or that the doors are not open yet.
import { useState, type FormEvent } from 'react'
import { enterCode, unlockScreen } from './access'
import { BrandLogo } from './BrandLogo'
import type { Access } from './api'

export function Door({ access, speakerView, refusal, onTry }: {
  access: Access; speakerView: boolean; refusal: string; onTry: () => void
}) {
  const [speaker, setSpeaker] = useState(speakerView)
  const [value, setValue] = useState('')
  const waiting = access.waiting
  const [error, setError] = useState('')

  const send = async (e: FormEvent) => {
    e.preventDefault()
    setError('')
    try {
      await (speaker ? unlockScreen(value) : enterCode(value))
      if (speaker) sessionStorage.setItem('speakerKey', value)
      setValue('')
      onTry()
    } catch (err) {
      setError((err as Error).message)
    }
  }

  return (
    <main className="door">
      <BrandLogo className="large" />
      <p className="k">DemoConf · live</p>
      {speaker ? <h1>Enter the speaker key</h1> : waiting ? (
        <>
          <h1>You are in. The doors are closed for now.</h1>
          <p>Keep this page open: it starts by itself when the speaker opens the doors.</p>
        </>
      ) : (
        <>
          <h1>{access.open ? 'Scan the code in the room' : 'The doors are not open'}</h1>
          <p>This companion is for the people at the talk. Scan the QR code on the big screen, or type the code shown with it.</p>
          {!access.open && <p className="note">It opens during the talk. If you already scanned, keep this page open.</p>}
        </>
      )}
      {(speaker || !waiting) && (
        <form onSubmit={send}>
          <input type={speaker ? 'password' : 'text'} value={value} onChange={e => setValue(e.target.value)}
            aria-label={speaker ? 'Speaker key' : 'Event code'} placeholder={speaker ? 'Speaker key' : 'Event code'}
            autoComplete="off" autoCapitalize={speaker ? 'none' : 'characters'} spellCheck={false} maxLength={speaker ? 200 : 12} />
          <button className="p" type="submit" disabled={!value.trim()}>Enter</button>
        </form>
      )}
      {(error || refusal) && <p className="error" role="alert">{error || refusal}</p>}
      <button className="chip" type="button" onClick={() => { setSpeaker(v => !v); setValue(''); setError('') }}>
        {speaker ? 'I am in the audience' : 'I am the speaker'}
      </button>
    </main>
  )
}
