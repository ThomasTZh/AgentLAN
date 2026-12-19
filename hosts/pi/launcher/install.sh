#!/usr/bin/env bash
# Install or remove the AgentLAN Pi desktop launcher.
#
#   hosts/pi/launcher/install.sh             # install (application menu + Desktop)
#   hosts/pi/launcher/install.sh uninstall   # remove both links
#   hosts/pi/launcher/install.sh status      # show installed paths
#
# The desktop entry is generated from agentlan-pi.desktop.in with this
# checkout's absolute paths and the detected terminal emulator, so rerun the
# installer after moving the repository. It adds its own AgentLAN Pi entry and
# does not modify existing desktop entries.

set -euo pipefail

HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
HOSTS_PI=$(cd -- "$HERE/.." && pwd)
TEMPLATE="$HERE/agentlan-pi.desktop.in"
ICON="$HERE/agentlan-pi.svg"
LAUNCHER="$HOSTS_PI/scripts/agentlan-pi-live.sh"
APPS="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
DESKTOP_DIR="${AGENTLAN_PI_DESKTOP_DIR:-$(xdg-user-dir DESKTOP 2>/dev/null || true)}"
DESKTOP_DIR="${DESKTOP_DIR:-$HOME/Desktop}"
MENU_LINK="$APPS/agentlan-pi.desktop"
DESKTOP_LINK="$DESKTOP_DIR/AgentLAN Pi.desktop"

fail() {
	echo "agentlan-pi launcher: $*" >&2
	exit 1
}

escape_sed() {
	printf '%s' "$1" | sed -e 's/[\\&|]/\\&/g'
}

detect_terminal() {
	local candidate=""
	if [ -n "${AGENTLAN_PI_TERMINAL:-}" ]; then
		candidate=$AGENTLAN_PI_TERMINAL
	else
		for name in konsole x-terminal-emulator xfce4-terminal xterm; do
			if command -v "$name" >/dev/null 2>&1; then
				candidate=$(command -v "$name")
				break
			fi
		done
		if [ -z "$candidate" ] && command -v gnome-terminal >/dev/null 2>&1; then
			candidate=$(command -v gnome-terminal)
		fi
	fi
	[ -n "$candidate" ] || fail "no terminal emulator found (install konsole/xterm or set AGENTLAN_PI_TERMINAL)"
	[ -x "$candidate" ] || fail "terminal emulator is not executable: $candidate"
	printf '%s' "$candidate"
}

uninstall() {
	rm -f -- "$MENU_LINK" "$DESKTOP_LINK"
	if command -v update-desktop-database >/dev/null 2>&1; then
		update-desktop-database "$APPS" >/dev/null 2>&1 || true
	fi
	echo "Removed:"
	echo "  $MENU_LINK"
	echo "  $DESKTOP_LINK"
}

install() {
	[ -f "$TEMPLATE" ] || fail "missing $TEMPLATE"
	[ -f "$ICON" ] || fail "missing the launcher icon $ICON"
	[ -x "$LAUNCHER" ] || fail "missing executable launcher $LAUNCHER"
	local terminal
	terminal=$(detect_terminal)
	local base
	base=$(basename -- "$terminal")
	local terminal_flag="-e"
	if [ "$base" = "gnome-terminal" ]; then
		terminal_flag="--"
	fi
	local exec_line
	exec_line="$terminal $terminal_flag \"$LAUNCHER\""
	mkdir -p -- "$APPS" "$DESKTOP_DIR"
	sed \
		-e "s|@EXEC@|$(escape_sed "$exec_line")|g" \
		-e "s|@HOSTS_PI@|$(escape_sed "$HOSTS_PI")|g" \
		-e "s|@ICON@|$(escape_sed "$ICON")|g" \
		"$TEMPLATE" > "$MENU_LINK"
	chmod 755 -- "$MENU_LINK"
	if command -v desktop-file-validate >/dev/null 2>&1; then
		desktop-file-validate "$MENU_LINK" || fail "generated desktop entry is invalid"
	fi
	ln -sfn -- "$MENU_LINK" "$DESKTOP_LINK"
	if command -v update-desktop-database >/dev/null 2>&1; then
		update-desktop-database "$APPS" >/dev/null 2>&1 || true
	fi
	echo "Installed:"
	echo "  $MENU_LINK"
	echo "  $DESKTOP_LINK"
	echo
	echo "Launch \"AgentLAN Pi\" from the desktop or application menu to start the"
	echo "host and open the loopback desktop page. The host starts without loading"
	echo "a model; a Pi child starts only when you send a prompt."
}

status() {
	if [ -f "$MENU_LINK" ]; then
		echo "Menu entry:  $MENU_LINK"
	else
		echo "Menu entry:  not installed"
	fi
	if [ -f "$DESKTOP_LINK" ]; then
		echo "Desktop link: $DESKTOP_LINK"
	else
		echo "Desktop link: not installed"
	fi
}

case "${1:-install}" in
	install) install ;;
	uninstall|remove) uninstall ;;
	status) status ;;
	-h|--help|help)
		sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
		;;
	*) fail "unknown command: $1 (use install, uninstall or status)" ;;
esac
