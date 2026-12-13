// The feedback on a CV, for the person who asked: what is strong, what to improve and how, what is missing. It is advice,
// not a decision: it is not sent to Acme and nothing here ranks the person.
import { Check, Lightbulb, Quote, Sparkles } from 'lucide-react'

export type CvReview = {
  headline: string
  dimensions: { name: string; level: 'strong' | 'good' | 'work'; note: string }[]
  strengths: { title: string; detail: string }[]
  improvements: { title: string; detail: string }[]
  missing: string[]
  rewrites: { before: string; after: string }[]
}

const LEVEL = { strong: 'Strong', good: 'Good', work: 'To work on' } as const

export function ReviewCard({ review }: { review: CvReview }) {
  return (
    <div className="card cvreview" role="group" aria-label="Your CV review">
      <p className="k">Your CV review</p>
      <h2 dir="auto">{review.headline}</h2>
      <ul className="cvdims">
        {review.dimensions.map(d => (
          <li key={d.name} className={d.level}>
            <b>{d.name}</b><span>{LEVEL[d.level]}</span>
            <small dir="auto">{d.note}</small>
          </li>
        ))}
      </ul>
      <h3><Check size={16} strokeWidth={2} aria-hidden="true" /> What works</h3>
      <ul className="cvpoints">
        {review.strengths.map(p => <li key={p.title}><b dir="auto">{p.title}</b><span dir="auto">{p.detail}</span></li>)}
      </ul>
      <h3><Lightbulb size={16} strokeWidth={2} aria-hidden="true" /> What to improve</h3>
      <ul className="cvpoints">
        {review.improvements.map(p => <li key={p.title}><b dir="auto">{p.title}</b><span dir="auto">{p.detail}</span></li>)}
      </ul>
      {review.missing.length > 0 && <>
        <h3><Sparkles size={16} strokeWidth={2} aria-hidden="true" /> What a reader looks for</h3>
        <ul className="cvmissing">{review.missing.map(m => <li key={m} dir="auto">{m}</li>)}</ul>
      </>}
      {review.rewrites.length > 0 && <>
        <h3><Quote size={16} strokeWidth={2} aria-hidden="true" /> Try saying it this way</h3>
        {review.rewrites.map(r => (
          <div key={r.before} className="cvrewrite">
            <p className="before" dir="auto">{r.before}</p>
            <p className="after" dir="auto">{r.after}</p>
          </div>
        ))}
      </>}
      <p className="note">Written by an AI model from your CV’s words only. It may be wrong, and it is not a hiring decision. Nothing was sent to Acme and nothing is kept.</p>
    </div>
  )
}
