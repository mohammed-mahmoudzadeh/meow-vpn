"""Shell variables and the GNOME system proxy."""
import shutil
import subprocess

from .config import load


NO_PROXY = "localhost,127.0.0.1,::1,192.168.0.0/16,10.0.0.0/8,172.16.0.0/12,.local"


def print_env(fish):
    cfg = load()
    http = f"http://127.0.0.1:{cfg['http_port']}"
    values = {"all_proxy": f"socks5h://127.0.0.1:{cfg['socks_port']}", "http_proxy": http,
              "https_proxy": http, "no_proxy": NO_PROXY}
    for name, value in values.items():
        for key in (name, name.upper()):
            print(f'set -gx {key} "{value}"' if fish else f'export {key}="{value}"')


def system_proxy(on):
    """System proxy of GNOME-based desktops (Ubuntu, Zorin, ...), used by their browsers."""
    if not shutil.which("gsettings"):
        print("No gsettings: set the proxy in your desktop's network settings.")
        return
    def put(schema, key, value):
        subprocess.run(["gsettings", "set", schema, key, str(value)], stderr=subprocess.DEVNULL)
    if on:
        cfg = load()
        for kind, port in (("http", "http_port"), ("https", "http_port"), ("socks", "socks_port")):
            put(f"org.gnome.system.proxy.{kind}", "host", "127.0.0.1")
            put(f"org.gnome.system.proxy.{kind}", "port", cfg[port])
    put("org.gnome.system.proxy", "mode", "manual" if on else "none")
