#!/usr/bin/env bash
# Stop the AgentLAN Pi host started by scripts/serve.sh or the desktop launcher.
#
# Usage: scripts/stop.sh
# Reads host.json from ~/.config/agentlan/pi/run (or AGENTLAN_PI_RUNTIME_DIR),
# asks the host to shut down (it closes its Pi children and sends the mDNS
# goodbye), waits, and removes stale runtime state.

set -uo pipefail
umask 077

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=common.sh
. "$SCRIPT_DIR/common.sh"

RUNTIME_DIR=$(agentlan_runtime_dir)
STATE="$RUNTIME_DIR/host.json"

case "${1:-}" in
	-h|--help)
		echo "Usage: scripts/stop.sh"
		echo "Stops the AgentLAN Pi host recorded in $STATE."
		exit 0
		;;
	"") ;;
	*)
		echo "stop: unknown argument: $1" >&2
		exit 2
		;;
esac

pid=$(json_field "$STATE" pid 2>/dev/null || true)
if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
	echo "AgentLAN Pi host is not running."
	rm -f -- "$STATE"
	exit 0
fi

echo "Stopping AgentLAN Pi host (PID $pid)..."
kill -TERM "$pid" 2>/dev/null || true
stopped=0
for _ in $(seq 1 150); do
	if ! kill -0 "$pid" 2>/dev/null || [ ! -f "$STATE" ]; then
		stopped=1
		break
	fi
	sleep 0.1
done
if [ "$stopped" = 0 ] && kill -0 "$pid" 2>/dev/null; then
	echo "stop: host did not exit in time; sending SIGKILL." >&2
	kill -KILL "$pid" 2>/dev/null || true
	sleep 0.2
fi
rm -f -- "$STATE"
echo "AgentLAN Pi host stopped."
