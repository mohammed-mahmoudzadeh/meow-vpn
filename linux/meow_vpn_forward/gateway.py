"""Finding the phone."""
import socket
import struct


def gateway():
    """Default gateway with the lowest metric: the phone, when on its hotspot."""
    best = None
    with open("/proc/net/route") as table:
        for line in list(table)[1:]:
            f = line.split()
            if f[1] == "00000000" and f[7] == "00000000" and int(f[3], 16) & 2:
                entry = (int(f[6]), socket.inet_ntoa(struct.pack("<L", int(f[2], 16))))
                best = min(best or entry, entry)
    if not best:
        raise OSError("no default gateway")
    return best[1]


def phone(cfg):
    return (gateway() if cfg["host"] == "auto" else cfg["host"]), cfg["port"]
