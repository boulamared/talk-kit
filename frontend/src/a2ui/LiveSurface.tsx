// A surface that lives outside the chat (a slide, the phone's live bar) and is updated in place. It is drawn
// by the A2UI renderer from the catalog it is given, and keeps the messages it was given for the X-ray.
import { A2uiSurface } from '@a2ui/react'
import { MessageProcessor } from '@a2ui/web_core'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import type { A2uiMessage } from '../api'

export type LiveCard = { id: string; create: A2uiMessage; update?: A2uiMessage[] }
export type SurfaceAction = {
  name: string; surfaceId: string; sourceComponentId: string; timestamp: string; context: Record<string, unknown>
}

type Props = {
  card: LiveCard; catalog: unknown; onAction?: (action: SurfaceAction) => void
  onMessages?: (id: string, messages: A2uiMessage[]) => void; fallback?: ReactNode
}

/** Give it key={card.id}: a different surface gets a renderer of its own. */
export function LiveSurface({ card, catalog, onAction, onMessages, fallback = null }: Props) {
  const version = JSON.stringify(card.update ?? [])
  const act = useRef(onAction)
  act.current = onAction
  const [state] = useState(() => {
    const processor = new MessageProcessor([catalog] as never, ((a: unknown) => act.current?.(a as SurfaceAction)) as never)
    try {
      processor.processMessages([card.create] as never)
      return { processor, ok: true, version, messages: [card.create] }
    } catch (e) {
      console.error('A2UI message refused by the renderer', e, card.create)
      return { processor, ok: false, version, messages: [card.create] }
    }
  })
  const applied = useRef(state.version)
  const [, redraw] = useState(0)

  useEffect(() => {
    if (state.ok && applied.current !== version) {
      applied.current = version
      try {
        state.processor.processMessages((card.update ?? []) as never)
        state.messages = [state.messages[0], ...(card.update ?? [])]
        redraw(n => n + 1)
      } catch (e) {
        console.error('A2UI update refused by the renderer', e, card.update)
      }
    }
    onMessages?.(card.id, state.messages)
  }, [version, onMessages])

  const surface = state.processor.model.surfacesMap.get(card.create.createSurface!.surfaceId)
  return state.ok && surface ? <A2uiSurface surface={surface as never} /> : <>{fallback}</>
}
