#!/bin/sh
# Install Meow VPN Forward system-wide: sudo ./install.sh
set -eu
[ "$(id -u)" -eq 0 ] || { echo "Run with sudo: sudo ./install.sh" >&2; exit 1; }
command -v python3 >/dev/null || { echo "python3 is required." >&2; exit 1; }
command -v systemctl >/dev/null || { echo "systemd is required." >&2; exit 1; }
exec python3 "$(dirname "$(realpath "$0")")/meow-vpn-forward" install
