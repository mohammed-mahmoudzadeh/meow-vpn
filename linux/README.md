# Meow VPN Forward

Use Meow VPN's "LAN share" from a Linux computer. It provides a SOCKS5 proxy on `127.0.0.1:1080`
and an HTTP proxy on `127.0.0.1:8118`.

Requires Python 3.7+ and systemd 247+.

## Install

On the phone, turn on the VPN and LAN share, and connect the computer to the phone's hotspot.

This downloads only the `linux` folder, installs it and removes the download (needs git 2.35+):

```sh
git clone --depth 1 --filter=blob:none --sparse https://github.com/mohammed-mahmoudzadeh/meow-vpn.git ~/meow-install \
  && git -C ~/meow-install sparse-checkout set --no-cone /linux/ \
  && sudo sh ~/meow-install/linux/install.sh \
  && sudo rm -rf ~/meow-install
```

From an existing checkout, run `sudo ./linux/install.sh`.

To update, run the same command again. If the phone and the computer share a router instead of a
hotspot, enter the phone's IP address during setup.

## Commands

| Task | Command |
|---|---|
| Start, stop or inspect the service | `sudo systemctl start\|stop\|status meow-vpn-forward` |
| Test the connection to the phone | `sudo meow-vpn-forward status` |
| Set or change the password | `sudo meow-vpn-forward password set` |
| Turn the password off | `sudo meow-vpn-forward password off` |
| Change the phone address | `sudo meow-vpn-forward setup` |
| Show the log | `meow-vpn-forward logs` |
| Proxy variables in every new terminal | `sudo meow-vpn-forward shell on\|off` |
| Variables in this terminal (bash, zsh) | `eval "$(meow-vpn-forward env)"` |
| Variables in this terminal (fish) | `meow-vpn-forward env --fish \| source` |
| GNOME system proxy, used by browsers | `meow-vpn-forward desktop on\|off` |
| Uninstall | `sudo meow-vpn-forward uninstall` |

This is a proxy, not a full VPN: only TCP traffic of programs that honor the proxy settings goes
through the phone.

## Layout

| Path | Purpose |
|---|---|
| `install.sh` | Installer |
| `meow-vpn-forward` | Launcher |
| `meow_vpn_forward/` | Program code |
| `systemd/` | Service unit |
| `tests/` | Tests: `python3 -m unittest discover -s tests` |
