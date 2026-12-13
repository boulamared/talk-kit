// A card with a slider: the person sets a team size and the verdict comes from the Scrum Guide's own limit
// (ten people or fewer). The verdict is worked out here, in code, never written by the model.
import { useState } from 'react'
import { t } from './i18n'

export const teamTip = (n: number): string => {
  if (n <= 2) return `At ${n}, it is hard to cover every skill: a Scrum Team is usually 3 to 9 people.`
  if (n <= 9) return `At ${n}, you are in the sweet spot: the Scrum Guide recommends 10 people or fewer.`
  if (n === 10) return 'Right at the limit: the Scrum Guide recommends 10 people or fewer.'
  return `At ${n}, communication gets harder: the Scrum Guide suggests several smaller teams aiming at the same product.`
}

export function TeamDial() {
  const [size, setSize] = useState(7)
  const [shown, setShown] = useState<number | null>(null)
  return (
    <div className="dial card">
      <strong>{t('How many people are in your team?')}</strong>
      <b className="dialv" aria-live="polite">{size} {t('people')}</b>
      <input type="range" min={1} max={30} value={size} aria-label={t('Team size')}
        onChange={e => { setSize(Number(e.target.value)); setShown(null) }} />
      <button type="button" className="p" onClick={() => setShown(size)}>{t('See what it says')}</button>
      {shown !== null && <p className="dialtip" role="status">{t(teamTip(shown))}</p>}
      <small className="rest">{t('Source: the Scrum Guide 2020. Worked out in code.')}</small>
    </div>
  )
}
