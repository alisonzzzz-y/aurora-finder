#!/usr/bin/env bash
# Asks the real model the controlled failure cases: polar day, twilight only, missing cloud,
# expired aurora data, and failed tools. Makes 12 short chats, billed to the OpenAI key you enter.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../backend"
if [[ -z "${OPENAI_API_KEY:-}" ]]; then
  # Hidden input; the key is passed to this one test run and is not written to disk.
  read -r -s -p "OpenAI API key (input is hidden): " OPENAI_API_KEY
  echo
fi
[[ -n "$OPENAI_API_KEY" ]] || { echo "No key entered; nothing was sent." >&2; exit 1; }
export OPENAI_API_KEY ASSISTANT_LIVE_EVAL=true
./mvnw --batch-mode -q test -Dtest=AssistantFaultLiveTest -Dsurefire.failIfNoSpecifiedTests=false || status=$?
report="$PWD/target/assistant-faults-live.md"
[[ -f "$report" ]] && echo "Answers saved to $report"
exit "${status:-0}"
