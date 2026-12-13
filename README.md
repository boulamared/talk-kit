# talk-kit

Give a talk the audience can use: live slides on the big screen, and a companion agent on every phone.
People scan a code, follow along, vote, ask for what they missed and send questions, in English, French or Arabic.

It is also a small, complete example of an intent-based interface: one front agent in front of headless
services, returning screens as data, with guardrails.

```
phone -> guard -> front agent -> tools (MCP) ----> services and rules
                       |      -> other agents (A2A)
                       -> screen description (A2UI) -> validator -> phone
```

## Start

Needs Java 21, Maven, Node, Python 3 and a model: [Ollama](https://ollama.com) locally, or an API key.

```bash
sh scripts/talk.sh setup
```

```bash
sh scripts/talk.sh dev
```

| View | URL |
|---|---|
| Audience | http://localhost:5173/ |
| Slides | http://localhost:5173/#slides |
| Projector | http://localhost:5173/#screen |
| Speaker (remote, notes, timer) | http://localhost:5173/#speaker |

The speaker key is `SPEAKER_KEY` in `.env`. On the slides: space or right arrow advances, left goes back,
Shift+arrow skips a slide, J shows the join code, L switches language.

## Make it your talk

With [Claude Code](https://claude.com/claude-code), open this folder and type `/new-talk`. The skill asks about
your talk, proposes an outline, writes the slides, notes, votes and translations, and checks them.

By hand: the slides are in `frontend/src/deck/`, the content in `backend/src/main/resources/`, the
translations in `scripts/i18n/`, the logos in `frontend/public/`. After editing, run:

```bash
sh scripts/talk.sh check
```

The names, company, programme and logos here are samples. Replace them all.

## Models

Set `AGENT_PROVIDER` in `.env`: `ollama`, `anthropic`, `google` or `litellm`. The optional front guard is a
small decision model reached through a LiteLLM gateway (`GUARD_MODEL`); without it, the rules in code still apply.
Without any model (`AGENT_ENABLED=false`), buttons, votes and slides keep working.

## Hosting

```bash
docker compose up --build
```

Before putting it on the internet: set `APP_SECRET`, `SPEAKER_KEY`, `EVENT_LOCK=true` and `SECURE_COOKIE=true`,
and serve it over HTTPS. The event lock is a door, not identity: anyone with the code gets in while the doors
are open. This is a starting point, not a hardened product: read the service rules before you trust it.

## Licence

Apache License 2.0. See `LICENSE` and `NOTICE`.
