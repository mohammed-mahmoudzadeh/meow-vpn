"""SOCKS5 client side: connections through the phone."""
import asyncio

from .gateway import phone


ERRORS = (OSError, asyncio.TimeoutError, asyncio.IncompleteReadError)


async def read_address(reader, kind):
    if kind == 1:
        raw = await reader.readexactly(4)
    elif kind == 4:
        raw = await reader.readexactly(16)
    elif kind == 3:
        size = await reader.readexactly(1)
        raw = size + await reader.readexactly(size[0])
    else:
        raise OSError("bad address type")
    return raw + await reader.readexactly(2)


async def connect(cfg, kind, address):
    """Open a connection through the phone. `address` is the SOCKS5 wire form."""
    reader, writer = await asyncio.wait_for(asyncio.open_connection(*phone(cfg)), 10)
    try:
        method = 2 if cfg["password"] else 0
        writer.write(bytes([5, 1, method]))
        if (await asyncio.wait_for(reader.readexactly(2), 10))[1] != method:
            raise OSError("the phone refused the login method: check the password setting")
        if method == 2:
            user, pw = cfg["user"].encode(), cfg["password"].encode()
            writer.write(bytes([1, len(user)]) + user + bytes([len(pw)]) + pw)
            if (await asyncio.wait_for(reader.readexactly(2), 10))[1] != 0:
                raise OSError("wrong password")
        writer.write(bytes([5, 1, 0, kind]) + address)
        head = await asyncio.wait_for(reader.readexactly(4), 20)
        if head[1] != 0:
            raise OSError("the phone could not connect (code %d)" % head[1])
        await read_address(reader, head[3])
        return reader, writer
    except BaseException:
        writer.close()
        raise


def domain(host, port):
    """SOCKS5 wire form (type 3) of a host name, resolved on the phone's side."""
    name = host.encode("idna")
    return 3, bytes([len(name)]) + name + port.to_bytes(2, "big")
