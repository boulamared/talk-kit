import { showCode } from './access'
import { BrandLogo } from './BrandLogo'
import type { Poll, Snapshot } from './api'
import { StageSurface } from './a2ui/StageSurface'
import { Chart } from './Generated'
import { joinUrl, useJoinCode } from './joinCode'

export function ScreenView({ polls, live }: { polls: Poll[]; live: Snapshot | null }) {
  const code = live?.door?.code
  const qr = useJoinCode(code)
  // nothing about a vote is shown until the speaker has opened it
  const poll = live?.state.opened ? polls.find(p => p.id === live.state.pollId) : undefined
  const results = poll && live?.results?.pollId === poll.id ? live.results : null
  const surface = results ? live?.stage?.find(c => c.kind === 'tally' || c.kind === 'result') : undefined
  const count = live?.questionCount ?? 0
  return (
    <main className="wide">
      <BrandLogo />
      <p className="k">{poll ? poll.k : 'DemoConf · live'}</p>
      <h1>{poll ? poll.q : 'Scan the QR code, then talk to the Front Agent'}</h1>
      <div className="grid2">
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          {results ? (
            <>
              {surface ? <StageSurface key={surface.id} card={surface}
                fallback={<Chart results={results} style="bars" highlight={0} />} />
                : <Chart results={results} style="bars" highlight={0} />}
              <div className="sumb">{results.summary}</div>
            </>
          ) : (
            <>
              <div className="qr" style={{ width: 360 }}>{qr && <img src={qr} alt={'QR code for ' + joinUrl} />}</div>
              <p>{joinUrl}{code && <> · code <b>{showCode(code)}</b></>}</p>
            </>
          )}
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <h2>Behind the screen</h2>
          <div className="tr">
            <span className="c">Front agent</span> → services (live trace, no personal data)
            {live?.events.length
              ? live.events.map((e, i) => <div key={i}><span className="h">{e.svc}</span>.{e.tool}{e.ok ? ' ✓' : ' ✗ refused'}</div>)
              : <div>waiting for the first call…</div>}
          </div>
          <p className="note">{count} question{count === 1 ? '' : 's'} sent to the speakers</p>
        </div>
      </div>
    </main>
  )
}
