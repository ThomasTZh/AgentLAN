# Shared helpers for the AgentLAN Pi host launcher/status scripts.
# Sourced by serve.sh, stop.sh, status.sh and agentlan-pi-live.sh.

agentlan_runtime_dir() {
	if [ -n "${AGENTLAN_PI_RUNTIME_DIR:-}" ]; then
		printf '%s' "$AGENTLAN_PI_RUNTIME_DIR"
	else
		printf '%s' "$HOME/.config/agentlan/pi/run"
	fi
}

json_field() {
	node --input-type=commonjs -e '
		const fs = require("fs");
		try {
			const data = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
			const value = process.argv[2].split(".").reduce((acc, key) => (acc == null ? undefined : acc[key]), data);
			if (value === undefined || value === null) process.exit(1);
			process.stdout.write(typeof value === "object" ? JSON.stringify(value) : String(value));
		} catch {
			process.exit(1);
		}
	' "$1" "$2" 2>/dev/null
}

json_first_pairing_uri() {
	node --input-type=commonjs -e '
		const fs = require("fs");
		try {
			const data = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
			const value = Array.isArray(data.pairingUris) ? data.pairingUris[0] : undefined;
			if (typeof value !== "string" || value.length === 0) process.exit(1);
			process.stdout.write(value);
		} catch {
			process.exit(1);
		}
	' "$1" 2>/dev/null
}

format_pin() {
	local pin=$1
	if [ "${#pin}" = 6 ]; then
		printf '%s %s' "${pin:0:3}" "${pin:3:3}"
	else
		printf '%s' "$pin"
	fi
}

host_running() {
	local state=$1
	local pid stat_state
	pid=$(json_field "$state" pid 2>/dev/null || true)
	[ -n "$pid" ] || return 1
	kill -0 "$pid" 2>/dev/null || return 1
	# Treat a zombie (an unreaped exited process) as stopped.
	if [ -r "/proc/$pid/stat" ]; then
		stat_state=$(cut -d' ' -f3 "/proc/$pid/stat" 2>/dev/null || true)
		[ "$stat_state" = "Z" ] && return 1
	fi
	return 0
}

print_host_info() {
	local state=$1
	local name url uri pin
	name=$(json_field "$state" name 2>/dev/null || true)
	url=$(json_field "$state" loopbackUrl 2>/dev/null || true)
	uri=$(json_first_pairing_uri "$state" 2>/dev/null || true)
	pin=$(json_field "$state" pin 2>/dev/null || true)
	echo "AgentLAN Pi host${name:+: $name}"
	[ -n "$url" ] && echo "  Desktop page: $url"
	[ -n "$uri" ] && echo "  Pairing URI:  $uri"
	[ -n "$pin" ] && echo "  PIN:          $(format_pin "$pin")"
	return 0
}
