#!/bin/sh
# Asks for your LiteLLM key without showing it, saves it in .env, then lists the models it can use.
cd "$(dirname "$0")/.." || exit 1
printf 'Paste your LiteLLM key, then press Return (it stays hidden): '
trap 'stty echo' EXIT INT TERM
stty -echo
IFS= read -r key
stty echo
echo
case $key in
  ''|*[!A-Za-z0-9._-]*) echo "That does not look like a key. Nothing was changed."; exit 1 ;;
esac
tmp=$(mktemp .env.XXXXXX.db) || exit 1   # *.db is ignored by Git
# shell built-ins only, so the key never shows up in the process list
while IFS= read -r line || [ -n "$line" ]; do
  case $line in LITELLM_API_KEY=*) ;; *) printf '%s\n' "$line" ;; esac
done < .env > "$tmp"
printf 'LITELLM_API_KEY=%s\n' "$key" >> "$tmp"
chmod 600 "$tmp" && mv "$tmp" .env
echo "Saved. Models available to this key:"
exec sh scripts/litellm-models.sh
