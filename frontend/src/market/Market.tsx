// The market's cards, drawn from the catalog: the market, a capability's form, and its answer.
import { useState } from 'react'
import { Coins, Contrast, Dices, Globe, Layers, Quote, Ruler, Shuffle, Store, Timer, Columns2 } from 'lucide-react'
import { t } from '../i18n'
import { items, say, type Item, type Lang, type Out } from './tools'
import { Visual } from './Visuals'

const ICONS: Record<string, typeof Coins> = { coins: Coins, ruler: Ruler, split: Columns2, timer: Timer, dice: Dices, shuffle: Shuffle, cards: Layers, quote: Quote, globe: Globe, contrast: Contrast }
export const CapIcon = ({ name, size = 20 }: { name: string; size?: number }) => {
  const Icon = ICONS[name] ?? Store
  return <Icon size={size} strokeWidth={1.8} aria-hidden="true" />
}

export function MarketCard({ only, installed, lang, onToggle }: { only?: string; installed: string[]; lang: Lang; onToggle: (id: string) => void }) {
  return (
    <div className="mk" role="list">
      {items.filter(i => !only || i.id === only).map(i => {
        const on = installed.includes(i.id)
        return (
          <div className="mk-row" role="listitem" key={i.id}>
            <span className="mk-mark"><CapIcon name={i.icon} /></span>
            <span className="mk-words">
              <b>{say(i.name, lang)}</b>
              <span>{say(i.description, lang)}</span>
              <small>{say(i.reach, lang)}</small>
            </span>
            <button type="button" className={on ? 'chip' : 'p'} onClick={() => onToggle(i.id)}>{on ? t('Remove') : t('Add')}</button>
          </div>
        )
      })}
    </div>
  )
}

export function CapForm({ item, lang, busy, onRun }: { item: Item; lang: Lang; busy: boolean; onRun: (args: Record<string, string | number>) => void }) {
  const [values, setValues] = useState<Record<string, string | number>>(() => Object.fromEntries(item.inputs.map(f => [f.key, f.default])))
  const set = (key: string, value: string | number) => setValues(v => ({ ...v, [key]: value }))
  return (
    <div className="mk-form">
      <strong>{say(item.name, lang)}</strong>
      <small>{say(item.description, lang)}</small>
      {item.inputs.map(f => (
        <label key={f.key} className="mk-field">
          <span>{say(f.label, lang)}</span>
          {f.type === 'enum' && f.ui === 'chips' ? (
            <span className="mk-chips">
              {f.options!.map(o => <button key={o.id} type="button" className={'chip' + (values[f.key] === o.id ? ' on' : '')} onClick={() => set(f.key, o.id)}>{say(o, lang)}</button>)}
            </span>
          ) : f.type === 'enum' ? (
            <select value={String(values[f.key])} onChange={e => set(f.key, e.target.value)}>{f.options!.map(o => <option key={o.id} value={o.id}>{say(o, lang)}</option>)}</select>
          ) : f.type === 'slider' ? (
            <span className="mk-slider"><b>{values[f.key]}</b><input type="range" min={f.min} max={f.max} value={Number(values[f.key])} onChange={e => set(f.key, Number(e.target.value))} /></span>
          ) : f.type === 'number' ? (
            <input type="number" inputMode="decimal" min={f.min} max={f.max} step="any" value={values[f.key]} onChange={e => set(f.key, e.target.value === '' ? '' : Number(e.target.value))} />
          ) : f.type === 'color' ? (
            <input type="color" value={String(values[f.key])} onChange={e => set(f.key, e.target.value)} />
          ) : (
            <input type="text" maxLength={f.max} value={String(values[f.key])} onChange={e => set(f.key, e.target.value)} />
          )}
        </label>
      ))}
      <button type="button" className="p" disabled={busy} onClick={() => onRun(values)}>{t('Go')}</button>
    </div>
  )
}

export function CapOut({ out }: { out: Out }) {
  return (
    <div className="mk-out">
      <strong>{out.title}</strong>
      <Visual art={out.art} />
      {out.text && <p>{out.text}</p>}
      {out.source && <small>{out.source}</small>}
    </div>
  )
}
