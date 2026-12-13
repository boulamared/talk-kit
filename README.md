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

Needs [Docker](https://docs.docker.com/get-docker/). On macOS or Linux (on Windows, use WSL):

```bash
sh scripts/talk.sh start
```

It writes `.env` with fresh secrets, builds, picks a free port and prints the addresses. The first run takes a
few minutes. Stop it with `sh scripts/talk.sh stop`.

To let phones on your Wi-Fi join (a trusted network: this is plain HTTP, with the event code on):

```bash
sh scripts/talk.sh start --lan
```

Open the slides from the address it prints, so that the QR code points to your computer. In the speaker view,
enter `SPEAKER_KEY` from `.env` and open the doors. Some networks block devices from seeing each other; try
yours before the day.

### Turn on the agent

Slides, votes and buttons work without a model. For the chat, do one of these, then start again:

- An API key, typed at a hidden prompt: `sh scripts/talk.sh key anthropic` (or `key google`). Calls are billed to you.
- A local model: install [Ollama](https://ollama.com) and run `ollama pull qwen2.5:7b` (about 5 GB). A larger
  model (`OLLAMA_MODEL` in `.env`) follows instructions better.

On the slides: space or right arrow advances, left goes back, Shift+arrow skips a slide, J shows the join code,
L switches language.

## Make it your talk

With [Claude Code](https://claude.com/claude-code), open this folder and type `/new-talk`. The skill asks about
your talk, proposes an outline, writes the slides, notes, votes and translations, and checks them.

By hand: the slides are in `frontend/src/deck/`, the content in `backend/src/main/resources/`, the
translations in `scripts/i18n/`, the logos in `frontend/public/`. After editing, run:

```bash
sh scripts/talk.sh check
```

The names, company, programme and logos here are samples. Replace them all.

## Without Docker

`sh scripts/talk.sh dev` needs Java 21, Maven, Node and Python 3. It prints the address of the dev server.

## Models

Set `AGENT_PROVIDER` in `.env`: `ollama`, `anthropic`, `google` or `litellm`. The optional front guard is a
small decision model reached through a LiteLLM gateway (`GUARD_MODEL`); without it, the rules in code still apply.
Without any model (`AGENT_ENABLED=false`), buttons, votes and slides keep working.

## Hosting

Before putting it on the internet: set `APP_SECRET`, `SPEAKER_KEY`, `EVENT_LOCK=true` and `SECURE_COOKIE=true`,
and serve it over HTTPS. The event lock is a door, not identity: anyone with the code gets in while the doors
are open. This is a starting point, not a hardened product: read the service rules before you trust it.

## Licence

Apache License 2.0. See `LICENSE` and `NOTICE`.
