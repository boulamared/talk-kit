// The Acme logo in two colourings of the same artwork, chosen by CSS from the background it sits on:
// as supplied (dark lettering, red mark) on light backgrounds, and all white on dark or red ones.
export function BrandLogo({ className = '' }: { className?: string }) {
  return (
    <span className={('brandlogo ' + className).trim()}>
      <img className="lg-dk" src="/logo.png" alt="Acme" width={640} height={189} />
      <img className="lg-wh" src="/logo-white.png" alt="" aria-hidden="true" width={640} height={189} />
    </span>
  )
}
