// One surface on the big screen (or in the speaker's preview), drawn from our big-screen catalog. The kept
// messages are what "Look under this slide" shows.
import type { ComponentProps } from 'react'
import { stageCatalog } from './catalog'
import { LiveSurface, type LiveCard } from './LiveSurface'

export type StageCard = LiveCard

export function StageSurface(props: Omit<ComponentProps<typeof LiveSurface>, 'catalog' | 'onAction'>) {
  return <LiveSurface {...props} catalog={stageCatalog} />
}
