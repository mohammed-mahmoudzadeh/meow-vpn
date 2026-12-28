"""Local HTTP proxy (CONNECT and plain requests)."""
import asyncio
from urllib.parse import urlsplit

from . import upstream
from .config import load
from .relay import relay


async def handle(reader, writer):
    try:
        head = (await reader.readuntil(b"\r\n\r\n")).decode("latin-1")
        lines = head.split("\r\n")
        method, target, version = lines[0].split(" ", 2)
        url = urlsplit("//" + target if method == "CONNECT" else target)
        destination = upstream.domain(url.hostname, url.port or 80)
        try:
            remote = await upstream.connect(load(), *destination)
        except upstream.ERRORS as e:
            print("connect failed:", e, flush=True)
            writer.write(b"HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n")
            return
        if method == "CONNECT":
            writer.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
        else:
            path = (url.path or "/") + ("?" + url.query if url.query else "")
            keep = [l for l in lines[1:] if l and not l.lower().startswith(("proxy-", "connection:"))]
            request = [f"{method} {path} {version}", *keep, "Connection: close", "", ""]
            remote[1].write("\r\n".join(request).encode("latin-1"))
        await relay(reader, writer, *remote)
    except (OSError, ValueError, AttributeError, asyncio.IncompleteReadError,
            asyncio.LimitOverrunError):
        pass
    finally:
        writer.close()
