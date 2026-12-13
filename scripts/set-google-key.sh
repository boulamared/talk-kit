#!/bin/sh
# Asks for your Gemini API key without showing it, saves it in .env as GOOGLE_API_KEY, then lists the Gemini
# models it can use for chat. The key is never printed or put on a command line.
cd "$(dirname "$0")/.." || exit 1
printf 'Paste your Gemini API key, then press Return (it stays hidden): '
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
  case $line in GOOGLE_API_KEY=*) ;; *) printf '%s\n' "$line" ;; esac
done < .env > "$tmp"
printf 'GOOGLE_API_KEY=%s\n' "$key" >> "$tmp"
chmod 600 "$tmp" && mv "$tmp" .env
echo "Saved. Gemini models this key can chat with:"
printf 'header = "x-goog-api-key: %s"\n' "$key" |
  curl -sS -m 20 -K - "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200" |
  python3 -I -c 'import json,sys
d=json.load(sys.stdin)
if "models" not in d: print("Google refused the request:", d.get("error",{}).get("message","check the key")); sys.exit(1)
print("\n".join(sorted(m["name"].removeprefix("models/") for m in d["models"] if "generateContent" in m.get("supportedGenerationMethods",[]) and "gemini" in m["name"])))'
