#!/usr/bin/env bash
# Report whether the AgentLAN Pi host launcher is running.
#
# Usage: scripts/status.sh
# Exit status: 0 when running, 3 when not running.

set -uo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=common.sh
. "$SCRIPT_DIR/common.sh"

RUNTIME_DIR=$(agentlan_runtime_dir)
STATE="$RUNTIME_DIR/host.json"

case "${1:-}" in
	-h|--help)
		echo "Usage: scripts/status.sh"
		echo "Prints runtime state for the AgentLAN Pi host (exit 0 running, 3 stopped)."
		exit 0
		;;
	"") ;;
	*)
		echo "status: unknown argument: $1" >&2
		exit 2
		;;
esac

if host_running "$STATE"; then
	pid=$(json_field "$STATE" pid 2>/dev/null || true)
	echo "AgentLAN Pi host: running (PID ${pid:-unknown})"
	print_host_info "$STATE"
	echo "  Runtime dir:  $RUNTIME_DIR"
	echo "  Stop with:    $SCRIPT_DIR/stop.sh"
	exit 0
fi

echo "AgentLAN Pi host: stopped"
exit 3
