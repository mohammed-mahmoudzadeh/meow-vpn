"""The `status` command."""
import asyncio
import socket

from . import upstream
from .config import load
from .gateway import phone


async def check_internet():
    reader, writer = await upstream.connect(load(), *upstream.domain("www.gstatic.com", 80))
    writer.write(b"GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n")
    status = await asyncio.wait_for(reader.readline(), 15)
    writer.close()
    if b" 204" not in status:
        raise OSError("unexpected answer")


def status():
    cfg = load()
    try:
        print("Phone: %s:%d" % phone(cfg))
        asyncio.run(check_internet())
        print("Internet through the phone: OK")
    except upstream.ERRORS as e:
        print("Internet through the phone: FAILED -", e or type(e).__name__)
    try:
        socket.create_connection(("127.0.0.1", cfg["socks_port"]), 2).close()
        print("Local proxy: listening")
    except OSError:
        print("Local proxy: not running (sudo systemctl start meow-vpn-forward)")
