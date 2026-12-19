#!/usr/bin/env bash
# Start the AgentLAN Pi host in the background and record its runtime state.
#
# Usage: scripts/serve.sh [host options...]
#   Options other than -h/--help are passed to src/cli.js (for example
#   --port 7691, --host 127.0.0.1, --name "Desk Pi", --no-mdns).
#
# Runtime state (host.json, mode 0600) lives in
# ~/.config/agentlan/pi/run by default; override with AGENTLAN_PI_RUNTIME_DIR.
# Use scripts/stop.sh to stop the host and scripts/status.sh to inspect it.
# The host starts without loading a model; a Pi child is spawned only on the
# first prompt.

set -uo pipefail
umask 077

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
HOSTS_PI_DIR=$(cd -- "$SCRIPT_DIR/.." && pwd)
# shellcheck source=common.sh
. "$SCRIPT_DIR/common.sh"

RUNTIME_DIR=$(agentlan_runtime_dir)
STATE="$RUNTIME_DIR/host.json"
OUT_LOG="$RUNTIME_DIR/host.out.log"
ERR_LOG="$RUNTIME_DIR/host.err.log"

usage() {
	cat <<'USAGE'
Usage: scripts/serve.sh [host options...]
  Starts the AgentLAN Pi host in the background (default port 7691) and
  writes host.json (PID, port, loopback page URL, PIN; mode 0600) to
  ~/.config/agentlan/pi/run (or AGENTLAN_PI_RUNTIME_DIR).
  Host options are passed to src/cli.js; -h/--help shows this message.
USAGE
}

host_args=()
while [ $# -gt 0 ]; do
	case "$1" in
		-h|--help) usage; exit 0 ;;
		*) host_args+=("$1") ;;
	esac
	shift
done

if ! command -v node >/dev/null 2>&1; then
	echo "serve: Node.js 22 or newer is required (node was not found on PATH)." >&2
	exit 1
fi

if host_running "$STATE"; then
	echo "AgentLAN Pi host is already running."
	print_host_info "$STATE"
	echo "Stop it with: $SCRIPT_DIR/stop.sh"
	exit 3
fi
rm -f -- "$STATE"

mkdir -p -- "$RUNTIME_DIR"
chmod 700 "$RUNTIME_DIR" 2>/dev/null || true
: > "$OUT_LOG"
: > "$ERR_LOG"
chmod 600 "$OUT_LOG" "$ERR_LOG" 2>/dev/null || true

command=(node "$HOSTS_PI_DIR/src/cli.js" --runtime-dir "$RUNTIME_DIR" --no-banner "${host_args[@]}")
if command -v setsid >/dev/null 2>&1; then
	setsid "${command[@]}" >>"$OUT_LOG" 2>>"$ERR_LOG" </dev/null &
else
	nohup "${command[@]}" >>"$OUT_LOG" 2>>"$ERR_LOG" </dev/null &
fi

host_pid=""
for _ in $(seq 1 150); do
	if [ -f "$STATE" ]; then
		host_pid=$(json_field "$STATE" pid 2>/dev/null || true)
		if [ -n "$host_pid" ] && kill -0 "$host_pid" 2>/dev/null; then
			break
		fi
		host_pid=""
	fi
	sleep 0.1
done

if [ -z "$host_pid" ] || ! kill -0 "$host_pid" 2>/dev/null; then
	echo "serve: the AgentLAN Pi host did not start." >&2
	if [ -s "$ERR_LOG" ]; then
		echo "--- host stderr ---" >&2
		tail -n 20 "$ERR_LOG" >&2 || true
	fi
	if [ -s "$OUT_LOG" ]; then
		echo "--- host stdout ---" >&2
		tail -n 20 "$OUT_LOG" >&2 || true
	fi
	rm -f -- "$STATE"
	exit 1
fi

echo "AgentLAN Pi host running (PID $host_pid)"
print_host_info "$STATE"
echo "Stop with: $SCRIPT_DIR/stop.sh"
