"""Runs both local proxies."""
import asyncio

from . import http_server, socks_server
from .config import load


async def serve():
    cfg = load()
    servers = [await asyncio.start_server(socks_server.handle, "127.0.0.1", cfg["socks_port"]),
               await asyncio.start_server(http_server.handle, "127.0.0.1", cfg["http_port"])]
    print(f"SOCKS5 127.0.0.1:{cfg['socks_port']}  HTTP 127.0.0.1:{cfg['http_port']}", flush=True)
    await asyncio.gather(*(s.serve_forever() for s in servers))
