"""Command line interface."""
import argparse
import asyncio
import sys

from . import desktop, health, server, service
from .config import NAME


def parser():
    top = argparse.ArgumentParser(prog=NAME, description="Meow VPN on Linux via the phone's LAN share.")
    commands = top.add_subparsers(dest="command", metavar="command")
    for name, text in (
        ("install", "install and start the service (sudo)"),
        ("uninstall", "remove everything (sudo)"),
        ("setup", "change the phone address or password (sudo)"),
        ("status", "test the connection to the phone (sudo)"),
        ("start", "start the service"),
        ("stop", "stop the service"),
        ("restart", "restart the service"),
        ("logs", "show the service log"),
        ("run", "run in the foreground"),
    ):
        commands.add_parser(name, help=text)
    secret = commands.add_parser("password", help="set, change or turn off the password (sudo)")
    secret.add_argument("action", choices=("set", "off"))
    env = commands.add_parser("env", help="print proxy variables for the shell")
    env.add_argument("--fish", action="store_true")
    auto = commands.add_parser("shell", help="proxy variables in every new terminal (sudo)")
    auto.add_argument("state", choices=("on", "off"))
    proxy = commands.add_parser("desktop", help="set the GNOME system proxy")
    proxy.add_argument("state", choices=("on", "off"))
    return top


def run():
    try:
        asyncio.run(server.serve())
    except KeyboardInterrupt:
        pass
    except OSError as e:
        sys.exit(f"Cannot listen: {e}. Is another proxy using the port?")


def main():
    top = parser()
    args = top.parse_args()
    command = args.command
    if command in ("install", "uninstall", "setup"):
        getattr(service, command)()
    elif command in ("start", "stop", "restart"):
        sys.exit(service.systemctl(command, NAME))
    elif command == "password":
        service.password(args.action)
    elif command == "status":
        service.need_root()
        health.status()
    elif command == "logs":
        service.logs()
    elif command == "run":
        run()
    elif command == "env":
        desktop.print_env(args.fish)
    elif command == "shell":
        service.shell_variables(args.state == "on")
    elif command == "desktop":
        desktop.system_proxy(args.state == "on")
    else:
        top.print_help()
