"""Local SOCKS5 proxy (TCP only)."""
import asyncio

from . import upstream
from .config import load
from .relay import relay
from .upstream import read_address


async def handle(reader, writer):
    try:
        head = await reader.readexactly(2)
        await reader.readexactly(head[1])
        writer.write(b"\x05\x00")
        version, command, _, kind = await reader.readexactly(4)
        address = await read_address(reader, kind)
        if command != 1:  # TCP only
            writer.write(b"\x05\x07\x00\x01" + bytes(6))
            return
        try:
            remote = await upstream.connect(load(), kind, address)
        except upstream.ERRORS as e:
            print("connect failed:", e, flush=True)
            writer.write(b"\x05\x01\x00\x01" + bytes(6))
            return
        writer.write(b"\x05\x00\x00\x01" + bytes(6))
        await relay(reader, writer, *remote)
    except (OSError, asyncio.IncompleteReadError):
        pass
    finally:
        writer.close()
