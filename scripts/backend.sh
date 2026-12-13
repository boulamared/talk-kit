#!/bin/sh
# Runs the backend with the settings from .env
cd "$(dirname "$0")/.." || exit 1
keep=$(env | grep -E '^(PORT|AGENT_ENABLED|AI_SCREENS)=' || true)
if [ -f .env ]; then set -a; . ./.env; set +a; fi
for pair in $keep; do export "$pair"; done
if [ -x /usr/libexec/java_home ]; then JAVA_HOME=$(/usr/libexec/java_home -v 21); export JAVA_HOME; fi
cd backend && exec mvn -q -B spring-boot:run
