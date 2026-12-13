---
name: new-talk
description: Turn this template into a new live talk from a topic, outline or existing slides. Use when the user wants to create or rewrite the talk, its slides, speaker notes, votes, companion content or translations.
---

# Build a talk with this kit

## 1. Ask first
Get, in one message: topic and audience, length and parts, speakers (name, role), event and date, languages
(English is the source; French and Arabic are built in), and the company or community the companion speaks for.
Never invent facts, figures, clients or quotes. Ask for them, or leave a [bracketed placeholder].

## 2. Outline, then confirm
Propose one line per slide with its type. Wait for a yes before writing.

## 3. Slide types
Slides are `<section>` elements in `frontend/src/deck/slides.html` (English, with speaker notes) and
`slides.fr.html` (French). Both must keep the same slides, types and reveal steps.

| Type | Markup | Use |
|---|---|---|
| Text | `<section>`, `class="ink"` or `"brand"` | most slides |
| Reveal step | `data-step` on an element | appears on the next key press |
| Join | `data-type="join"` | the QR code |
| Vote | `<section data-type="vote" data-id="ID">` | `ID` is a poll in `polls.json` |
| Recap | `data-recap` | counted in "catch me up" |
| Live agent | `data-type="command"` | watch the agent work |
| Guard | `data-type="guard"` | prompt injection, live |
| Open question | `data-type="open"` | one sentence from each phone |
| Questions | `data-type="questions"` | the last slide |

Every section has a `data-key`: one sentence saying its point. Put what to say in `<aside class="notes">`.
Keep a slide to one idea; a room cannot read a paragraph.

## 4. Content files (backend/src/main/resources)
- `polls.json`: votes: `id`, `k`, `q`, `o` (choices), `ins` (one line per choice, shown if it wins).
- `profile.json`: talk and speakers. `company.json`: what the companion says about your organisation.
- `programme.json`: sessions people can reserve. `topics.json`: the prepared notes behind "Go deeper".

## 5. Translations
Add a row `("English", "French", "Arabic"),` to `scripts/i18n/talk.py` for every new text.

## 6. Check
Run `sh scripts/talk.sh check`: it builds and runs every test except `TalkTest.java`, which reads the sample
talk by slide position and fails with a new one. `sh scripts/talk.sh test` runs it too: update its expected
positions and titles for the new slides, never the rules it tests. If another test fails because it reads
sample content, do the same. Then run `sh scripts/talk.sh start`, open the slides address it prints, and look
at every slide in both languages for overflow and overlap.

## Rules that must survive any edit
- The model proposes, the code decides: a change is recorded only after a person confirms it.
- Tools stay narrow and typed; limits live in the services.
- Screens are data from the catalog, never code.
- Secrets live in `.env` only.
