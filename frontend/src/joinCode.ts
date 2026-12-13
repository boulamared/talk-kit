// The address people scan to open the companion. Hosted, it is simply the address the slides are served
// from; VITE_PUBLIC_URL overrides it when the two differ.
import QRCode from 'qrcode'
import { useEffect, useState } from 'react'

export const joinUrl: string = import.meta.env.VITE_PUBLIC_URL || window.location.origin + '/'

/** True when the code points at this computer only, so a phone scanning it would get nowhere. */
export const joinUrlIsLocal = /^https?:\/\/(localhost|127\.|\[::1\])/.test(joinUrl)

/** With the event lock on, the code travels inside the QR code, so scanning is all it takes. */
/** The take-home report's address as a code, for the closing slide. */
export function useReportCode() {
  const [qr, setQr] = useState('')
  useEffect(() => { QRCode.toDataURL(new URL('rapport-demo-conf.pdf', joinUrl).href, { margin: 1, width: 600 }).then(setQr) }, [])
  return qr
}

export function useJoinCode(code?: string | null) {
  const [qr, setQr] = useState('')
  const target = code ? joinUrl + '#join=' + code : joinUrl
  useEffect(() => { QRCode.toDataURL(target, { margin: 1, width: 800 }).then(setQr) }, [target])
  return qr
}
