// One icon set for the agent experience (Lucide). The server still sends short marks such as "⏪" or "✦" in
// its texts; they are drawn here as Lucide icons, so the server's messages and tests stay as they are.
import { Download,
  ArrowDown, Building2, BriefcaseBusiness, CalendarCheck, CalendarDays, ChartColumn, Check, ChevronRight, CircleCheck,
  CreditCard, ExternalLink, Gamepad2, LayoutGrid, Mail, MessageCircle, MicVocal, Paperclip, Plug, Presentation, Receipt,
  RotateCcw, Scale, Send, Ticket, Vote, X, Cloud, CloudDrizzle, CloudFog, CloudLightning, CloudRain, CloudSnow, CloudSun,
  History, MapPin, ShieldAlert, Sparkles, Sun, ShoppingBag, Package, Truck, Minus, Plus, type LucideIcon,
} from 'lucide-react'

const MARKS: [string, LucideIcon][] = [
  ['⏪', History],
  ['✨', Sparkles],
  ['✦', Sparkles],
  ['📍', MapPin],
  ['🛡️', ShieldAlert],
  ['🛡', ShieldAlert],
  ['✓', CircleCheck],
]

/** A text whose leading mark (and a trailing 👇) is drawn as an icon. */
export function Marked({ text, size = 16 }: { text: string; size?: number }) {
  let rest = text
  let Lead: LucideIcon | null = null
  for (const [mark, icon] of MARKS) {
    if (rest.startsWith(mark)) {
      Lead = icon
      rest = rest.slice(mark.length).replace(/^[️\s]+/, '')
      break
    }
  }
  const down = /\s*👇\s*$/u.test(rest)
  if (down) rest = rest.replace(/\s*👇\s*$/u, '')
  if (!Lead && !down) return <>{text}</>
  return (
    <>
      {Lead && <Lead className="mark" size={size} strokeWidth={1.8} aria-hidden="true" />}
      {rest}
      {down && <ArrowDown className="mark after" size={size} strokeWidth={1.8} aria-hidden="true" />}
    </>
  )
}

const SKY: Record<string, LucideIcon> = {
  'Clear': Sun,
  'Partly cloudy': CloudSun,
  'Cloudy': Cloud,
  'Fog': CloudFog,
  'Drizzle': CloudDrizzle,
  'Showers': CloudDrizzle,
  'Rain': CloudRain,
  'Snow': CloudSnow,
  'Snow showers': CloudSnow,
}

/** The weather service's sky, as an icon. */
export function SkyIcon({ sky, size }: { sky: string; size: number }) {
  const Icon = SKY[sky] ?? CloudLightning
  return <Icon className="sky" size={size} strokeWidth={1.6} role="img" aria-label={sky} />
}

/** Icon names a card may give an option instead of an emoji. */
// the same names as the server's design pass (backend a2ui/Design.java)
const NAMED: Record<string, LucideIcon> = {
  bag: ShoppingBag, box: Package, truck: Truck, minus: Minus, plus: Plus,
  pin: MapPin, history: History, chart: ChartColumn, game: Gamepad2, calendar: CalendarDays, mic: MicVocal,
  sun: CloudSun, building: Building2, work: BriefcaseBusiness, mail: Mail, spark: Sparkles, menu: LayoutGrid,
  slide: Presentation, reserve: CalendarCheck, plug: Plug, invoice: Receipt, pay: CreditCard, chat: MessageCircle,
  send: Send, clip: Paperclip, ticket: Ticket, cancel: X, dispute: Scale, retry: RotateCcw, vote: Vote, check: Check,
  link: ExternalLink, download: Download,
}

/** A named icon inside a button or a link, or nothing for an unknown name. */
export function NamedIcon({ name, size = 16 }: { name?: string; size?: number }) {
  const Icon = name ? NAMED[name] : undefined
  return Icon ? <Icon className="mark" size={size} strokeWidth={1.8} aria-hidden="true" /> : null
}

/** An option's icon: a named Lucide icon, or the text it was given (an emoji or a number). */
export function OptionIcon({ icon }: { icon: string }) {
  const Icon = NAMED[icon]
  return Icon
    ? <span className="icon drawn" aria-hidden="true"><Icon size={18} strokeWidth={1.8} /></span>
    : <span className="icon" aria-hidden="true">{icon}</span>
}

export const Chevron = () => <ChevronRight className="chev" size={18} strokeWidth={1.8} aria-hidden="true" />
