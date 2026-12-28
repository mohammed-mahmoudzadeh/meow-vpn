"""End to end: client -> local proxy -> fake phone (SOCKS5 with password) -> echo server."""
import asyncio
import sys
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from meow_vpn_forward import http_server, socks_server, upstream
from meow_vpn_forward.config import DEFAULTS
from meow_vpn_forward.relay import relay

PASSWORD = "secret"


async def echo(reader, writer):
    writer.write(await reader.read(100))
    writer.close()


async def fake_phone(reader, writer):
    await reader.readexactly(3)
    writer.write(b"\x05\x02")
    _, size = await reader.readexactly(2)
    await reader.readexactly(size)
    password = await reader.readexactly((await reader.readexactly(1))[0])
    ok = password == PASSWORD.encode()
    writer.write(bytes([1, 0 if ok else 1]))
    if not ok:
        writer.close()
        return
    await reader.readexactly(4)
    host = await reader.readexactly((await reader.readexactly(1))[0])
    port = int.from_bytes(await reader.readexactly(2), "big")
    remote = await asyncio.open_connection(host.decode(), port)
    writer.write(b"\x05\x00\x00\x01" + bytes(6))
    await relay(reader, writer, *remote)
    writer.close()


class ProxyTest(unittest.TestCase):
    def run_through(self, handler, hello, password=PASSWORD):
        """Send `hello` (which names the echo port) then ping; return everything received."""
        async def scenario():
            servers = [await asyncio.start_server(h, "127.0.0.1", 0)
                       for h in (echo, fake_phone, handler)]
            echo_port, phone_port, local_port = (s.sockets[0].getsockname()[1] for s in servers)
            cfg = {**DEFAULTS, "host": "127.0.0.1", "port": phone_port, "password": password}
            with mock.patch(f"{handler.__module__}.load", return_value=cfg):
                reader, writer = await asyncio.open_connection("127.0.0.1", local_port)
                for part in hello(echo_port):
                    writer.write(part)
                    await writer.drain()
                    await asyncio.sleep(0.1)
                received = await asyncio.wait_for(reader.read(), 5)
            writer.close()
            for server in servers:
                server.close()
            return received

        return asyncio.run(scenario())

    @staticmethod
    def socks_hello(port):
        kind, address = upstream.domain("localhost", port)
        return b"\x05\x01\x00", bytes([5, 1, 0, kind]) + address, b"ping"

    def test_socks(self):
        self.assertTrue(self.run_through(socks_server.handle, self.socks_hello).endswith(b"ping"))

    def test_wrong_password(self):
        reply = self.run_through(socks_server.handle, self.socks_hello, password="wrong")
        self.assertNotIn(b"ping", reply)

    def test_http_connect(self):
        reply = self.run_through(http_server.handle, lambda port: (
            f"CONNECT localhost:{port} HTTP/1.1\r\n\r\n".encode(), b"ping"))
        self.assertIn(b"200 Connection established", reply)
        self.assertTrue(reply.endswith(b"ping"))


if __name__ == "__main__":
    unittest.main()
