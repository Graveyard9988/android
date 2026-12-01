#!/usr/bin/env bash
set -euo pipefail
repo="$(cd "$(dirname "$0")/../../.." && pwd)"
exec jj -R "$repo/worktree" --ignore-working-copy log -r 'roots(conflicts() & ::inugram)'
