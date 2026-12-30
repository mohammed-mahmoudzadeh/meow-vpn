# Meow VPN

A simple VPN for Android, powered by [Xray-core](https://github.com/XTLS/Xray-core) and
[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel).

## Contents

- [Features](#features)
- [Install](#install)
- [Usage](#usage)
- [LAN sharing](#lan-sharing)
- [Linux](#linux)
- [Build from source](#build-from-source)

## Features

- Connect from Quick Settings.
- Picks a working server and switches automatically when it fails.
- VLESS and Trojan servers.
- Iranian websites are reached directly.
- Shares the connection with other devices on your local network.

## Install

Requires Android 10 or newer.

1. Download an APK from [Releases](https://github.com/mohammed-mahmoudzadeh/meow-vpn/releases).
   Most phones need `arm64-v8a`. If unsure, use `universal`.
2. Install it.

The app has no launcher icon.

## Usage

1. Open Quick Settings, edit the tiles and add **Meow VPN**.
2. Tap the tile to connect. Allow the VPN permission the first time.
3. Tap it again to disconnect.

## LAN sharing

1. Long-press the tile to open the app info, then open the app's additional settings.
2. Turn on **Share connection**.
3. On the other device, use the shown address as a SOCKS5 proxy on port `1080`.
   The username is `meow` and the password is shown on the same screen.

## Linux

To use the shared connection on a Linux computer, follow the [Linux guide](linux/README.md).

## Build from source

1. Put `libXray.aar` ([libXray](https://github.com/XTLS/libXray)) and `hev-socks5-tunnel.aar`
   ([hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)) in `app/libs/`.
2. Download the geo databases: `tools/geo/download_geo.sh`
3. Build the blocklist: `tools/geo/build_blocklist.sh` ([details](tools/geo/README.md))
4. Build: `./gradlew assembleRelease`

To change the built-in server list, see [tools/configs/README.md](tools/configs/README.md).
