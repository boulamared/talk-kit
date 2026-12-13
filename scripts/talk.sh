#!/bin/sh
# The talk kit's commands. Run: sh scripts/talk.sh <command>
#   start [--lan]        build and run everything with Docker; --lan lets phones on your Wi-Fi join
#   stop                 stop it (votes are kept)
#   key anthropic|google save an API key for the agent (typed, never shown)
#   logs                 follow the server's log
#   dev                  local development without Docker (Java 21, Maven, Node); Ctrl-C stops
#   export               rebuild the server's copy of the slides and translations after editing them
#   check                export, build, and test the rules (all but the sample talk's own tests)
#   test                 every test, including those that expect the sample talk
set -eu
cd "$(dirname "$0")/.."

# value of KEY in .env (empty when unset)
get() { [ -f .env ] && sed -n "s/^$1=//p" .env | tail -1 || true; }
# set KEY=value in .env; the value is passed through the environment, never on a command line
put() {
  VALUE="$2" awk -v k="$1" 'BEGIN{v=ENVIRON["VALUE"]} index($0,k"=")==1{print k"="v; f=1; next} {print} END{if(!f) print k"="v}' .env > .env.tmp
  chmod 600 .env.tmp && mv .env.tmp .env
}
make_env() {
  [ -f .env ] && return 0
  (umask 077; cp .env.example .env)
  put APP_SECRET "$(openssl rand -hex 32)"
  put SPEAKER_KEY "$(openssl rand -hex 16)"
  echo "Wrote .env with fresh secrets."
}
export_talk() {
  command -v python3 >/dev/null || { echo "python3 not found: using the slides as last exported."; return 0; }
  python3 scripts/export-deck.py >/dev/null && python3 scripts/i18n/build.py >/dev/null
}
# decides, for this run only, whether there is a model to talk to
pick_model() {
  case "$(get AGENT_PROVIDER)" in
    anthropic) [ -n "$(get ANTHROPIC_API_KEY)" ] && { echo "Agent: Claude."; return; } ;;
    google) [ -n "$(get GOOGLE_API_KEY)" ] && { echo "Agent: Gemini."; return; } ;;
    litellm) [ -n "$(get LITELLM_BASE_URL)" ] && { echo "Agent: your LiteLLM gateway."; return; } ;;
    *)
      model=$(get OLLAMA_MODEL); model=${model:-qwen2.5:7b}
      if curl -fsS --max-time 2 http://127.0.0.1:11434/api/tags 2>/dev/null | grep -qF "\"$model\""; then echo "Agent: $model on Ollama."; return; fi ;;
  esac
  export AGENT_ENABLED=false AI_SCREENS=false
  echo "Agent: off (no model found). Slides, votes and buttons work. To turn it on:"
  echo "  sh scripts/talk.sh key anthropic     (or: key google)"
  echo "  or install Ollama and run: ollama pull qwen2.5:7b"
}
free_port() {
  p=$1
  while curl -s -o /dev/null --max-time 1 "http://127.0.0.1:$p" || [ $? != 7 ]; do p=$((p + 1)); done
  echo "$p"
}
lan_ip() { ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || hostname -I 2>/dev/null | cut -d' ' -f1; }

start() {
  command -v docker >/dev/null || { echo "Docker is needed: https://docs.docker.com/get-docker/ (or use: talk.sh dev)"; exit 1; }
  docker info >/dev/null 2>&1 || { echo "Docker is installed but not running: start it and try again."; exit 1; }
  make_env
  export_talk
  pick_model
  running=$(docker compose port web 80 2>/dev/null | sed 's/.*://' || true)
  if [ -n "$running" ] && [ "$running" != 0 ]; then WEB_PORT=$running; else WEB_PORT=$(free_port "${WEB_PORT:-8089}"); fi
  export WEB_PORT
  host=localhost
  if [ "${1:-}" = "--lan" ]; then
    ip=$(lan_ip || true)
    [ -n "$ip" ] || { echo "No Wi-Fi or network address found."; exit 1; }
    host=$ip
    # on a shared network the event code and the doors are on
    export WEB_BIND=0.0.0.0 EVENT_LOCK=true
  fi
  docker compose up -d --build
  i=0
  until curl -fsS -o /dev/null --max-time 2 "http://127.0.0.1:$WEB_PORT/api/access"; do
    i=$((i + 1)); [ $i -lt 90 ] || { echo "The server did not answer. See: sh scripts/talk.sh logs"; exit 1; }
    sleep 2
  done
  echo
  echo "Slides     http://$host:$WEB_PORT/#slides"
  echo "Speaker    http://$host:$WEB_PORT/#speaker"
  echo "Audience   http://$host:$WEB_PORT/"
  echo "Speaker key: the SPEAKER_KEY line in .env"
  if [ "$host" != localhost ]; then
    echo "Open the slides from the address above so the QR code points to it, then open the doors in the speaker view."
    echo "This is plain HTTP for a trusted network. On the internet, serve it over HTTPS."
  fi
}

case "${1:-}" in
  start) start "${2:-}" ;;
  stop) docker compose down ;;
  logs) docker compose logs -f backend ;;
  key)
    case "${2:-}" in
      anthropic) name=ANTHROPIC_API_KEY ;;
      google) name=GOOGLE_API_KEY ;;
      *) echo "Use: sh scripts/talk.sh key anthropic|google"; exit 1 ;;
    esac
    make_env
    printf '%s (hidden): ' "$name"
    trap 'stty echo 2>/dev/null || true' EXIT INT TERM
    stty -echo 2>/dev/null || true
    read -r value
    stty echo 2>/dev/null || true
    echo
    [ -n "$value" ] || { echo "Nothing entered."; exit 1; }
    put "$name" "$value"
    put AGENT_PROVIDER "$2"
    if [ "$2" = google ] && [ -z "$(get GOOGLE_MODEL)" ]; then put GOOGLE_MODEL gemini-flash-lite-latest; fi
    echo "Saved in .env. Run: sh scripts/talk.sh start" ;;
  dev)
    make_env
    export_talk
    pick_model
    [ -d frontend/node_modules ] || npm --prefix frontend ci
    PORT=$(free_port "${PORT:-8080}"); DEV_PORT=$(free_port "${DEV_PORT:-5173}")
    export PORT DEV_PORT
    sh scripts/backend.sh & server=$!
    trap 'kill "$server" 2>/dev/null || true' EXIT INT TERM
    npm --prefix frontend run dev ;;
  export) export_talk ;;
  check)
    export_talk
    [ -d frontend/node_modules ] || npm --prefix frontend ci
    npm --prefix frontend run build
    mvn -q -B -f backend/pom.xml clean test -Dtest='!TalkTest' -Dsurefire.failIfNoSpecifiedTests=false
    echo "Built, and the tests passed." ;;
  test)
    export_talk
    mvn -q -B -f backend/pom.xml clean package ;;
  *) sed -n '2,10p' "$0"; exit 1 ;;
esac
