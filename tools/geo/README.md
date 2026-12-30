# Geo files

All files here go to `app/src/main/assets/geo/` and are not committed.

## Iran databases (geoip.dat, geosite.dat)

Required to build the app:

```sh
tools/geo/download_geo.sh
```

## Blocklist (nsfw.dat)

The app blocks the domains in `app/src/main/assets/geo/nsfw.dat`, for the phone and for LAN
sharing clients. The file is not committed, so build it before building the app.

### Build it

Requires git, curl, python3 and Go 1.24+.

```sh
tools/geo/build_blocklist.sh
./gradlew assembleRelease
```

Run it again whenever you want a newer list.

### What the script does

1. Clones [domain-list-to-geosite](https://github.com/svobodacenter/domain-list-to-geosite).
2. Downloads `nsfw_abp.txt` from
   [Pi-hole-Optimized-Blocklists](https://github.com/zachlagden/Pi-hole-Optimized-Blocklists)
   (about 529,000 domains).
3. Converts lines such as `||example.com^` to `example.com`. **This step is required:** the
   converter keeps the ABP symbols as part of the domain, so the result would block nothing.
4. Serves the list on `127.0.0.1` and runs the converter with the category name `nsfw`.
5. Writes `app/src/main/assets/geo/nsfw.dat`.

### How it is used

The routing rule is `ext:nsfw.dat:nsfw` to the `block` outbound (`routing/Blocklist.kt`).

A site can get through if the app cannot see its name, for example with Encrypted Client Hello
combined with the browser's own encrypted DNS.
