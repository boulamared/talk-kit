#!/bin/sh
# Lists the model names your LiteLLM key can use. Reads .env; the key is never printed or put on a command line.
cd "$(dirname "$0")/.." || exit 1
set -a; . ./.env; set +a
[ -n "$LITELLM_API_KEY" ] || { echo "LITELLM_API_KEY is empty in .env"; exit 1; }
printf 'header = "Authorization: Bearer %s"\n' "$LITELLM_API_KEY" |
  curl -sS -m 20 --fail-with-body -K - "$LITELLM_BASE_URL/models" |
  python3 -I -c 'import json,sys; d=json.load(sys.stdin); print("\n".join(sorted(m["id"] for m in d["data"])) if "data" in d else "The gateway refused the request. Check the key.")'
