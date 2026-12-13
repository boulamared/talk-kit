// "Look under this slide": the A2UI messages the big screen received, next to what it drew with them.
import type { A2uiMessage } from './api'

const kind = (m: A2uiMessage) =>
  m.createSurface ? 'createSurface' : m.updateDataModel ? 'updateDataModel' : m.updateComponents ? 'updateComponents' : 'message'

export function UnderTheSlide({ surface, messages, onClose }: {
  surface?: string; messages?: A2uiMessage[]; onClose: () => void
}) {
  return (
    <aside className="under" aria-label="Under the slide">
      <header>
        <b>Under this slide</b>
        <button onClick={onClose}>Close</button>
      </header>
      {surface && messages ? (
        <>
          <p>A2UI v1.0 · surface <code>{surface}</code>. The agent sends this data; the screen draws it with its own components.
            Components point at figures with <code>@path</code>.</p>
          {messages.map((m, i) => (
            <details key={surface + i} open={i === 0}>
              <summary>{kind(m)}</summary>
              <pre>{JSON.stringify(m, null, 2)}</pre>
            </details>
          ))}
        </>
      ) : (
        <p>This slide is part of the prepared deck: ordinary web page content, not A2UI. Show an open vote, a result, the recap or a
          drafted slide to see the messages.</p>
      )}
    </aside>
  )
}
