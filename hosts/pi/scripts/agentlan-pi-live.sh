#!/usr/bin/env bash
# Start the AgentLAN Pi host and open its loopback desktop page.
#
# Double-clicked from the installed "AgentLAN Pi" desktop entry (or run from a
# terminal). It starts the host via scripts/serve.sh, prints the desktop page
# URL, pairing URI and PIN, opens the page in the browser, and keeps the window
# open while the host runs. Closing the window or Ctrl+C stops the host.
# The host starts without loading a model; a Pi child starts only when a chat
# is prompted. Standalone Pi terminal sessions are not live-followed.
#
# Usage: agentlan-pi-live.sh [--no-browser] [host options...]
#   --no-browser   do not try to open the page in a browser
#   host options   passed through to scripts/serve.sh / src/cli.js
# Env:
#   AGENTLAN_PI_LAUNCHER_NO_BROWSER=1   same as --no-browser
#   AGENTLAN_PI_BROWSER                 browser command (default xdg-open/gio/open)
#   AGENTLAN_PI_RUNTIME_DIR             runtime state directory override

set -uo pipefail
umask 077

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
HOSTS_PI_DIR=$(cd -- "$SCRIPT_DIR/.." && pwd)
# shellcheck source=common.sh
. "$SCRIPT_DIR/common.sh"

RUNTIME_DIR=$(agentlan_runtime_dir)
STATE="$RUNTIME_DIR/host.json"
BROWSER_ENABLED=1
if [ "${AGENTLAN_PI_LAUNCHER_NO_BROWSER:-0}" = 1 ]; then
	BROWSER_ENABLED=0
fi

usage() {
	cat <<'USAGE'
Usage: scripts/agentlan-pi-live.sh [--no-browser] [host options...]
  Starts the AgentLAN Pi host (default port 7691), opens the loopback desktop
  page, prints the pairing PIN/URI, and waits. Ctrl+C or closing the terminal
  stops the host. --no-browser only prints the page URL.
USAGE
}

host_args=()
while [ $# -gt 0 ]; do
	case "$1" in
		-h|--help) usage; exit 0 ;;
		--no-browser) BROWSER_ENABLED=0 ;;
		*) host_args+=("$1") ;;
	esac
	shift
done

open_page() {
	local url=$1
	[ "$BROWSER_ENABLED" = 1 ] || return 0
	[ -n "$url" ] || return 0
	if [ -n "${AGENTLAN_PI_BROWSER:-}" ]; then
		local -a browser=()
		read -r -a browser <<< "$AGENTLAN_PI_BROWSER"
		if [ "${#browser[@]}" -gt 0 ]; then
			"${browser[@]}" "$url" >/dev/null 2>&1 &
			return 0
		fi
	fi
	if command -v xdg-open >/dev/null 2>&1; then
		xdg-open "$url" >/dev/null 2>&1 &
		return 0
	fi
	if command -v gio >/dev/null 2>&1; then
		gio open "$url" >/dev/null 2>&1 &
		return 0
	fi
	if command -v open >/dev/null 2>&1; then
		open "$url" >/dev/null 2>&1 &
		return 0
	fi
	echo "Open $url in your browser."
	return 0
}

if host_running "$STATE"; then
	url=$(json_field "$STATE" loopbackUrl 2>/dev/null || true)
	echo "AgentLAN Pi host is already running."
	print_host_info "$STATE"
	open_page "$url"
	exit 0
fi

if ! bash "$SCRIPT_DIR/serve.sh" "${host_args[@]}"; then
	echo
	echo "The AgentLAN Pi host did not start."
	if [ -t 0 ] && [ -t 1 ] && [ "${AGENTLAN_PI_LAUNCHER_NO_PAUSE:-0}" != 1 ]; then
		printf '\nPress Enter to close this window. '
		read -r _ || true
	fi
	exit 3
fi

url=$(json_field "$STATE" loopbackUrl 2>/dev/null || true)
host_pid=$(json_field "$STATE" pid 2>/dev/null || true)
if [ -z "$url" ] || [ -z "$host_pid" ] || ! kill -0 "$host_pid" 2>/dev/null; then
	echo "agentlan-pi-live: could not read $STATE" >&2
	bash "$SCRIPT_DIR/stop.sh" >/dev/null 2>&1 || true
	exit 1
fi

echo
echo "Opening the AgentLAN Pi desktop page (loopback only): $url"
open_page "$url"
echo "Keep this window open while you use the page; Ctrl+C or closing it stops the host."
echo "Stop helper: $SCRIPT_DIR/stop.sh"

cleanup() {
	local code=${1:-0}
	trap - EXIT HUP INT TERM
	if host_running "$STATE"; then
		echo
		echo "Stopping the AgentLAN Pi host..."
		bash "$SCRIPT_DIR/stop.sh" >/dev/null 2>&1 || true
	fi
	exit "$code"
}
trap 'cleanup 130' INT HUP TERM
trap 'cleanup $?' EXIT

while [ -f "$STATE" ] && kill -0 "$host_pid" 2>/dev/null; do
	sleep 0.5 &
	wait $! 2>/dev/null || true
done

if [ ! -f "$STATE" ] || ! host_running "$STATE"; then
	echo
	echo "The AgentLAN Pi host stopped."
fi
exit 0
