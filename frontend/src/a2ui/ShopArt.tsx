// The demo store's product pictures, drawn here: the server only names one of them, so no picture ever comes from
// the agent or from outside the app.
const RED = '#E84137', INK = '#2B3640', SOFT = '#F4E3DF', LINE = '#C9D1D6'

export const ART = ['tee', 'mug', 'cap', 'tote', 'notebook', 'stickers', 'hoodie', 'bottle'] as const
export type Art = (typeof ART)[number]

/** The companion's face, small, as the print on the goods. */
const Lion = ({ x, y, r }: { x: number; y: number; r: number }) => (
  <g>
    <circle cx={x} cy={y} r={r} fill="#F2A33A" />
    <circle cx={x} cy={y + r * 0.12} r={r * 0.62} fill="#FBD38D" />
    <circle cx={x - r * 0.22} cy={y} r={r * 0.08} fill={INK} /><circle cx={x + r * 0.22} cy={y} r={r * 0.08} fill={INK} />
    <path d={`M${x - r * 0.14} ${y + r * 0.28} q${r * 0.14} ${r * 0.14} ${r * 0.28} 0`} stroke={INK} strokeWidth={r * 0.08} fill="none" strokeLinecap="round" />
  </g>
)

const DRAW: Record<Art, React.ReactNode> = {
  tee: <><path d="M38 26 L22 36 L28 52 L36 48 L36 96 L84 96 L84 48 L92 52 L98 36 L82 26 Q74 34 60 34 Q46 34 38 26Z" fill={RED} /><Lion x={60} y={62} r={13} /></>,
  hoodie: <><path d="M40 30 L22 44 L26 98 L36 98 L36 58 L36 100 L84 100 L84 58 L84 98 L94 98 L98 44 L80 30 Q76 20 60 20 Q44 20 40 30Z" fill={INK} /><path d="M46 30 Q60 46 74 30" stroke={LINE} strokeWidth="3" fill="none" /><rect x="44" y="74" width="32" height="14" rx="4" fill="#3A4652" /><Lion x={60} y={56} r={10} /></>,
  mug: <><rect x="30" y="34" width="46" height="56" rx="6" fill="#fff" stroke={INK} strokeWidth="3" /><path d="M76 46 h8 a10 10 0 0 1 0 28 h-8" stroke={INK} strokeWidth="5" fill="none" /><rect x="30" y="34" width="46" height="10" fill={RED} /><Lion x={53} y={66} r={11} /><path d="M44 24 q4 -6 0 -12 M56 24 q4 -6 0 -12" stroke={LINE} strokeWidth="3" fill="none" strokeLinecap="round" /></>,
  cap: <><path d="M26 74 Q26 38 60 36 Q94 38 94 74Z" fill={RED} /><path d="M60 74 L104 74 Q104 84 92 84 L60 84Z" fill={INK} /><circle cx="60" cy="36" r="4" fill={INK} /><Lion x={52} y={60} r={9} /></>,
  tote: <><path d="M44 40 Q44 18 60 18 Q76 18 76 40" stroke={INK} strokeWidth="4" fill="none" /><path d="M30 40 L90 40 L86 100 L34 100Z" fill={SOFT} stroke={INK} strokeWidth="3" /><text x="60" y="66" textAnchor="middle" fontFamily="Sora, Arial" fontWeight="700" fontSize="11" fill={INK}>BACKLOG</text><rect x="44" y="74" width="32" height="4" rx="2" fill={RED} /><rect x="44" y="82" width="24" height="4" rx="2" fill={LINE} /></>,
  notebook: <><rect x="34" y="22" width="54" height="76" rx="5" fill={INK} /><rect x="34" y="22" width="9" height="76" fill={RED} /><rect x="52" y="40" width="28" height="4" rx="2" fill="#fff" /><rect x="52" y="50" width="20" height="4" rx="2" fill={LINE} /><text x="66" y="82" textAnchor="middle" fontFamily="Sora, Arial" fontWeight="700" fontSize="11" fill="#fff">RETRO</text></>,
  stickers: <><rect x="24" y="30" width="36" height="36" rx="10" fill={RED} transform="rotate(-10 42 48)" /><text x="42" y="53" textAnchor="middle" fontFamily="Sora, Arial" fontWeight="700" fontSize="11" fill="#fff" transform="rotate(-10 42 48)">MCP</text><circle cx="78" cy="46" r="18" fill={INK} /><text x="78" y="50" textAnchor="middle" fontFamily="Sora, Arial" fontWeight="700" fontSize="11" fill="#fff">A2A</text><rect x="40" y="70" width="44" height="26" rx="13" fill="#fff" stroke={INK} strokeWidth="3" /><text x="62" y="87" textAnchor="middle" fontFamily="Sora, Arial" fontWeight="700" fontSize="11" fill={INK}>A2UI</text></>,
  bottle: <><rect x="50" y="14" width="20" height="12" rx="3" fill={INK} /><path d="M46 26 h28 v8 q8 6 8 16 v44 a8 8 0 0 1 -8 8 h-28 a8 8 0 0 1 -8 -8 v-44 q0 -10 8 -16z" fill="#7CC6F2" /><rect x="38" y="56" width="44" height="22" fill="#fff" opacity=".85" /><Lion x={60} y={67} r={8} /><path d="M56 14 L52 4 M64 14 L68 4" stroke={RED} strokeWidth="3" strokeLinecap="round" /></>,
}

export function ShopArt({ art, size = 96 }: { art: string; size?: number }) {
  const known = (ART as readonly string[]).includes(art) ? (art as Art) : 'stickers'
  return (
    <svg className="shopart" viewBox="0 0 120 120" width={size} height={size} role="img" aria-hidden="true">
      <rect width="120" height="120" rx="18" fill="#F6F7F8" />
      {DRAW[known]}
    </svg>
  )
}
