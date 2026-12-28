"""Paths and user settings."""
import json
import os
from pathlib import Path


NAME = "meow-vpn-forward"
CONFIG = Path(f"/etc/{NAME}.json")
UNIT = Path(f"/etc/systemd/system/{NAME}.service")
LIB = Path(f"/usr/local/lib/{NAME}")
BIN = Path(f"/usr/local/bin/{NAME}")

DEFAULTS = {"host": "auto", "port": 1080, "user": "meow", "password": "",
            "socks_port": 1080, "http_port": 8118}
NO_PROXY = "localhost,127.0.0.1,::1,192.168.0.0/16,10.0.0.0/8,172.16.0.0/12,.local"


def load():
    # systemd hands the service its own copy; the file itself is readable by root only.
    secret = os.environ.get("CREDENTIALS_DIRECTORY")
    path = Path(secret) / "config" if secret else CONFIG
    try:
        return {**DEFAULTS, **json.loads(path.read_text())}
    except (FileNotFoundError, PermissionError):
        return dict(DEFAULTS)


def save(cfg):
    """Root-only file: it holds the LAN share password."""
    with open(os.open(CONFIG, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        json.dump(cfg, f, indent=2)
