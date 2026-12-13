#!/bin/sh
# Measures the real front guard on sample messages in English, French and Arabic, with the settings in .env.
# It calls your gateway once per sample. The key is never printed.
cd "$(dirname "$0")/.." || exit 1
set -a; . ./.env; set +a
[ -n "$GUARD_MODEL" ] || { echo "GUARD_MODEL is empty in .env"; exit 1; }
# a setting left empty must not hide the gateway settings it falls back to
[ -n "$GUARD_BASE_URL" ] || unset GUARD_BASE_URL
[ -n "$GUARD_API_KEY" ] || unset GUARD_API_KEY
if [ -x /usr/libexec/java_home ]; then JAVA_HOME=$(/usr/libexec/java_home -v 21); export JAVA_HOME; fi
cd backend && GUARD_LIVE=1 exec mvn -q -B test -Dtest=GuardLiveTest -Dsurefire.failIfNoSpecifiedTests=false
