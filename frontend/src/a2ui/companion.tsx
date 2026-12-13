import { SkyIcon } from '../icons'
// The two companion widgets that need their own drawing. Every value arrives from the server's services.
type Day = { date: string; min: number; max: number; rainChance: number; sky: string; icon: string }
type Now = { temperature: number; sky: string; icon: string; wind: number }

// a plain date has no time zone: read and write it as UTC so no phone shows the day before
const dayName = (date: string, options: Intl.DateTimeFormatOptions) => {
  const parsed = new Date(date + 'T00:00:00Z')
  return Number.isNaN(parsed.getTime()) ? date : parsed.toLocaleDateString('en-GB', { ...options, timeZone: 'UTC' })
}

export function Weather({ city, now, days, eventDay, tip }: {
  city: string; now?: Now; days: Day[]; eventDay?: Day; tip: string
}) {
  if (!now) return null
  return (
    <div className="card weather">
      <p className="k">{city}</p>
      <div className="now">
        <SkyIcon sky={now.sky} size={48} /><b>{now.temperature}°</b>
        <p>{now.sky}<br /><span className="note">Wind {now.wind} km/h</span></p>
      </div>
      <ul className="days">
        {days.map(d => (
          <li key={d.date}>
            <span>{dayName(d.date, { weekday: 'short' })}</span>
            <SkyIcon sky={d.sky} size={22} />
            <b>{d.max}°</b><small>{d.min}°</small>
          </li>
        ))}
      </ul>
      {eventDay && (
        <p className="talkday">
          <SkyIcon sky={eventDay.sky} size={30} />
          <span><b>Talk day, {dayName(eventDay.date, { day: 'numeric', month: 'long' })}</b><br />
            {eventDay.sky} · {eventDay.min}° to {eventDay.max}° · rain {eventDay.rainChance}%</span>
        </p>
      )}
      <p><b>{tip}</b></p>
    </div>
  )
}

type Slot = { title: string; speakers: string; date: string; time?: string; room?: string }

/** One talk. Putting yourself on its list is a proposal the agent turns into a yes or no; the calendar file is made by the server. */
export function TalkSlot({ going, calendarUrl, onAdd, ...slot }: Slot & { going?: boolean; calendarUrl?: string; onAdd?: () => void }) {
  return (
    <div className="card talkslot">
      <div className="date" aria-hidden="true">
        <b>{dayName(slot.date, { day: 'numeric' })}</b><span>{dayName(slot.date, { month: 'short' })}</span>
      </div>
      <div>
        <h2 dir="auto">{slot.title}</h2>
        <p className="note">{slot.speakers}</p>
        <p className="note">{dayName(slot.date, { weekday: 'long', day: 'numeric', month: 'long' })}
          {' · '}{slot.time || 'time to be announced'}{slot.room ? ' · ' + slot.room : ''}</p>
        {going ? (
          <>
            <p className="going">You are on the list</p>
            {calendarUrl && <a className="btn p" href={calendarUrl} download>Add to my calendar</a>}
          </>
        ) : onAdd && <button type="button" className="chip" onClick={onAdd}>Add me to this talk</button>}
      </div>
    </div>
  )
}
