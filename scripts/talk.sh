#!/bin/sh
# The talk kit's commands. Run from anywhere: sh scripts/talk.sh <command>
#   setup   copy .env.example to .env with fresh secrets, and install the web app's packages
#   export  rebuild the server's copy of the slides and the translations after you edit them
#   check   export, then build everything and run all the tests
#   dev     start the server and the web app for local work (Ctrl-C stops both)
set -eu
cd "$(dirname "$0")/.."

export_talk() { python3 scripts/export-deck.py && python3 scripts/i18n/build.py; }

case "${1:-}" in
  setup)
    if [ ! -f .env ]; then
      secret=$(openssl rand -hex 32); key=$(openssl rand -hex 16)
      sed -e "s/^APP_SECRET=.*/APP_SECRET=$secret/" -e "s/^SPEAKER_KEY=.*/SPEAKER_KEY=$key/" .env.example > .env
      echo "Wrote .env. Your speaker key is the SPEAKER_KEY line in it."
    else
      echo ".env already exists: left as it is."
    fi
    npm --prefix frontend ci ;;
  export) export_talk ;;
  check)
    export_talk
    npm --prefix frontend run build
    mvn -q -B -f backend/pom.xml clean package ;;
  dev)
    sh scripts/backend.sh & server=$!
    trap 'kill "$server" 2>/dev/null || true' EXIT INT TERM
    npm --prefix frontend run dev ;;
  *) sed -n '2,6p' "$0"; exit 1 ;;
esac
