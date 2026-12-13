// The phone's live bar. It follows the big screen: every word and figure in it arrives in the server's
// surface; only open or closed is decided here.
import { useState, type ReactNode } from 'react'

type Props = { number: number; total: number; title: string; body: ReactNode; actions: ReactNode }

export function NowPanel({ number, total, title, body, actions }: Props) {
  const [open, setOpen] = useState(false)
  if (number === 0) return <div className="nowbar"><p className="note">{title}</p></div>
  return (
    <div className="nowbar" onClick={e => {
      // a tap on anything but the heading closes the bar, so the chat it changed is in view
      const button = (e.target as HTMLElement).closest('button')
      if (button && !button.classList.contains('nowhead')) setOpen(false)
    }}>
      <button type="button" className="nowhead" aria-expanded={open} onClick={() => setOpen(o => !o)}>
        <span className="dot" aria-hidden="true" />
        <span className="what">
          <small>On screen · {number} of {total}</small>
          <b key={number + title}>{title}</b>
        </span>
        <span className="toggle">{open ? 'Hide' : 'Follow'}</span>
      </button>
      <progress max={total} value={number} aria-label="Progress through the slides" />
      {open && <div className="nowbody" aria-live="polite">{body}</div>}
      <div className="row nowactions">{actions}</div>
    </div>
  )
}
