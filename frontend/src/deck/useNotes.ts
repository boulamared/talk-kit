// Speaker notes are not part of the app's files: the server hands them out for the speaker key only.
import { useEffect, useState } from 'react'
import { api } from '../api'
import { BY_DOORS } from './slides'

/** One entry per slide, empty where a slide has none; null until they have arrived. */
export function useNotes(speakerKey: string) {
  const [notes, setNotes] = useState<(string | null)[] | null>(null)
  useEffect(() => {
    if (!speakerKey) return
    let gone = false
    let retry: number | undefined
    const load = () => api<string[]>('/speaker/notes', undefined, speakerKey === BY_DOORS ? {} : { 'X-Speaker-Key': speakerKey })
      .then(list => { if (!gone) setNotes(list.map(n => n || null)) })
      .catch(() => { if (!gone) retry = window.setTimeout(load, 5000) })
    void load()
    return () => { gone = true; window.clearTimeout(retry) }
  }, [speakerKey])
  return speakerKey ? notes : null
}
