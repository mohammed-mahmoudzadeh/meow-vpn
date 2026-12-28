"""Installing, removing and controlling the systemd service."""
import getpass
import os
import shutil
import subprocess
import sys
from pathlib import Path

from . import shell
from .config import BIN, CONFIG, LIB, NAME, UNIT, load, save


PACKAGE = Path(__file__).resolve().parent
ROOT = PACKAGE.parent


def systemctl(*args):
    if not shutil.which("systemctl"):
        sys.exit(f"No systemd here. Use: {NAME} run")
    return subprocess.run(["systemctl", *args]).returncode


def logs():
    subprocess.run(["journalctl", "-u", NAME, "-n", "50", "--no-pager"])


def need_root():
    if os.geteuid() != 0:
        sys.exit("Run this with sudo.")


def setup():
    need_root()
    cfg = load()
    host = input(f"Phone address ('auto' = hotspot) [{cfg['host']}]: ").strip()
    cfg["host"] = host or cfg["host"]
    cfg["password"] = getpass.getpass("LAN share password (empty if turned off): ")
    save(cfg)
    print("Saved", CONFIG)
    if UNIT.exists():
        systemctl("restart", NAME)


def copy_program():
    """Copy to LIB, readable by the service's unprivileged user whatever the umask is."""
    if ROOT == LIB:
        return
    shutil.rmtree(LIB, ignore_errors=True)
    target = LIB / PACKAGE.name
    shutil.copytree(PACKAGE, target, ignore=shutil.ignore_patterns("__pycache__"))
    (LIB / "systemd").mkdir()
    shutil.copy(ROOT / "systemd" / UNIT.name, LIB / "systemd")
    shutil.copy(ROOT / NAME, LIB / NAME)
    for path in [LIB, *LIB.rglob("*")]:
        path.chmod(0o755 if path.is_dir() or path.name == NAME else 0o644)


def install():
    need_root()
    copy_program()
    if BIN.exists() or BIN.is_symlink():
        BIN.unlink()
    BIN.symlink_to(LIB / NAME)
    setup()
    shutil.copy(LIB / "systemd" / UNIT.name, UNIT)
    UNIT.chmod(0o644)
    systemctl("daemon-reload")
    systemctl("enable", NAME)
    systemctl("restart", NAME)
    if input("Set proxy variables automatically in new terminals? [Y/n] ").strip().lower() != "n":
        shell.enable()
    else:
        shell.disable()
    print(f"\nInstalled. Check with: sudo {NAME} status")


def password(action):
    """Set, change or turn off the password this computer uses for the phone."""
    need_root()
    cfg = load()
    new = ""
    if action == "set":
        new = getpass.getpass("New LAN share password: ")
        if not new:
            sys.exit("Empty password, nothing changed. To turn it off: password off")
        if len(new.encode()) > 255:
            sys.exit("The password is too long.")
        if getpass.getpass("Repeat it: ") != new:
            sys.exit("The passwords differ, nothing changed.")
    cfg["password"] = new
    save(cfg)
    if UNIT.exists():
        systemctl("restart", NAME)
    print("Password saved." if new else "Password turned off.")
    print("Use the same setting in LAN share on the phone.")


def shell_variables(on):
    need_root()
    if on:
        shell.enable()
        print("New terminals get the proxy variables. Log out and in for graphical apps.")
    else:
        shell.disable()
        print("Removed. Open terminals keep the variables until closed.")


def uninstall():
    need_root()
    if shutil.which("systemctl"):
        systemctl("disable", "--now", NAME)
    for path in (UNIT, CONFIG, BIN):
        if path.exists() or path.is_symlink():
            path.unlink()
    shell.disable()
    shutil.rmtree(LIB, ignore_errors=True)
    systemctl("daemon-reload")
    print("Removed. If you used 'desktop on', turn the system proxy off in your settings.")
