#!/usr/bin/env python3
"""Encrypt / decrypt the default server configs shipped with the app.

    pip install cryptography

    tools/configs/meow_crypt.py keygen                 # once; private key stays OUTSIDE the repository
    tools/configs/meow_crypt.py encrypt                # tools/private/default_configs.txt -> assets/default_configs.enc
    tools/configs/meow_crypt.py decrypt --in FILE.enc  # public key only; this is what the app does

File format "MEOWENC1" (all integers big-endian):

    magic "MEOWENC1" (8) | key id (4) | block length (2) | block | nonce (12) | AES-GCM ciphertext + tag

The content is encrypted with a random AES-256-GCM key. That key and a SHA-256 digest of the
file are wrapped by the RSA *private* key operation (PKCS#1 v1.5 type-1 padding), so the app
recovers them with the *public* key. Only the holder of the private key can produce a file the
app accepts, and any modification is detected.

NOTE: anyone who has the public key (it is inside the app and the repository) can decrypt the
file. This protects authenticity and keeps the configs out of plain sight, not their secrecy.
"""
import argparse
import base64
import getpass
import hashlib
import os
import struct
import sys
import time
from pathlib import Path

try:
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:
    sys.exit("Missing dependency. Install it with: pip install cryptography")

REPO = Path(__file__).resolve().parents[2]
ASSETS = REPO / "app" / "src" / "main" / "assets"

DEFAULT_PRIVATE_KEY = Path.home() / ".meow-keys" / "defaults_private.pem"
DEFAULT_PUBLIC_KEY = ASSETS / "defaults_public_key.pem"
DEFAULT_PLAINTEXT = REPO / "tools" / "private" / "default_configs.txt"
DEFAULT_ENCRYPTED = ASSETS / "default_configs.enc"

MAGIC = b"MEOWENC1"
KEY_ID_LEN = 4
NONCE_LEN = 12
AES_KEY_LEN = 32
DIGEST_LEN = 32


def fail(message):
    sys.exit(f"error: {message}")


# ---------------------------------------------------------------- RSA helpers

def public_der(public_key):
    return public_key.public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )


def key_id(public_key):
    return hashlib.sha256(public_der(public_key)).digest()[:KEY_ID_LEN]


def pad_type1(payload, k):
    if len(payload) > k - 11:
        fail("payload too large for this RSA key")
    return b"\x00\x01" + b"\xff" * (k - len(payload) - 3) + b"\x00" + payload


def unpad_type1(em):
    if len(em) < 11 or em[0] != 0 or em[1] != 1:
        raise ValueError("bad padding")
    i = 2
    while i < len(em) and em[i] == 0xFF:
        i += 1
    if i < 10 or i >= len(em) or em[i] != 0:
        raise ValueError("bad padding")
    return em[i + 1:]


def private_op(private_key, em):
    numbers = private_key.private_numbers()
    n = numbers.public_numbers.n
    c = pow(int.from_bytes(em, "big"), numbers.d, n)
    return c.to_bytes((n.bit_length() + 7) // 8, "big")


def public_op(public_key, block):
    numbers = public_key.public_numbers()
    k = (numbers.n.bit_length() + 7) // 8
    if len(block) != k:
        raise ValueError("wrong block size")
    c = int.from_bytes(block, "big")
    if c >= numbers.n:
        raise ValueError("block out of range")
    return pow(c, numbers.e, numbers.n).to_bytes(k, "big")


# ------------------------------------------------------------ container format

def encrypt_bytes(private_key, plaintext):
    public_key = private_key.public_key()
    k = (public_key.key_size + 7) // 8
    kid = key_id(public_key)

    aes_key = os.urandom(AES_KEY_LEN)
    nonce = os.urandom(NONCE_LEN)
    ciphertext = AESGCM(aes_key).encrypt(nonce, plaintext, MAGIC + kid)
    digest = hashlib.sha256(MAGIC + kid + nonce + ciphertext).digest()

    block = private_op(private_key, pad_type1(aes_key + digest, k))
    return MAGIC + kid + struct.pack(">H", len(block)) + block + nonce + ciphertext


def decrypt_bytes(public_key, blob):
    """Mirror of DefaultConfigsCrypto.kt in the app."""
    try:
        if blob[: len(MAGIC)] != MAGIC:
            raise ValueError("not a Meow encrypted file")
        pos = len(MAGIC)
        kid = blob[pos:pos + KEY_ID_LEN]
        pos += KEY_ID_LEN
        if kid != key_id(public_key):
            raise ValueError("file was encrypted with a different key")
        (block_len,) = struct.unpack(">H", blob[pos:pos + 2])
        pos += 2
        block = blob[pos:pos + block_len]
        pos += block_len
        nonce = blob[pos:pos + NONCE_LEN]
        pos += NONCE_LEN
        ciphertext = blob[pos:]
        if len(block) != block_len or len(nonce) != NONCE_LEN or len(ciphertext) < 16:
            raise ValueError("file is truncated")

        payload = unpad_type1(public_op(public_key, block))
        if len(payload) != AES_KEY_LEN + DIGEST_LEN:
            raise ValueError("bad key block")
        aes_key, digest = payload[:AES_KEY_LEN], payload[AES_KEY_LEN:]
        if hashlib.sha256(MAGIC + kid + nonce + ciphertext).digest() != digest:
            raise ValueError("file was modified (digest mismatch)")
        return AESGCM(aes_key).decrypt(nonce, ciphertext, MAGIC + kid)
    except ValueError:
        raise
    except Exception as exc:  # cryptography.exceptions.InvalidTag etc.
        raise ValueError(f"authentication failed ({exc.__class__.__name__})") from exc


# ------------------------------------------------------------------- key files

def inside_git_repo(path):
    path = path.resolve()
    return any((p / ".git").exists() for p in [path, *path.parents])


def load_private_key(path):
    if not path.is_file():
        fail(f"private key not found: {path} (run 'keygen' first)")
    data = path.read_bytes()
    try:
        return serialization.load_pem_private_key(data, password=None)
    except TypeError:
        passphrase = getpass.getpass(f"Passphrase for {path}: ").encode()
        try:
            return serialization.load_pem_private_key(data, password=passphrase)
        except ValueError:
            fail("wrong passphrase")


def load_public_key(path):
    if not path.is_file():
        fail(f"public key not found: {path}")
    return serialization.load_pem_public_key(path.read_bytes())


# -------------------------------------------------------------------- commands

def cmd_keygen(args):
    private_path = Path(args.private_key).expanduser()
    public_path = Path(args.public_key)

    if inside_git_repo(private_path):
        fail(f"refusing to write the private key inside a git repository: {private_path}")
    if private_path.exists() and not args.force:
        fail(f"{private_path} already exists (use --force to replace it; "
             "files encrypted with the old key will stop working in new apps)")

    if args.passphrase:
        first = getpass.getpass("New passphrase for the private key: ")
        if not first:
            fail("empty passphrase")
        if first != getpass.getpass("Repeat passphrase: "):
            fail("passphrases do not match")
        protection = serialization.BestAvailableEncryption(first.encode())
    else:
        # Default: no passphrase to forget. The file is created with mode 600 in a 700 folder.
        protection = serialization.NoEncryption()

    key = rsa.generate_private_key(public_exponent=65537, key_size=args.bits)

    private_path.parent.mkdir(parents=True, exist_ok=True)
    os.chmod(private_path.parent, 0o700)
    fd = os.open(private_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as handle:
        handle.write(key.private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            protection,
        ))

    public_path.parent.mkdir(parents=True, exist_ok=True)
    public_path.write_bytes(key.public_key().public_bytes(
        serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo
    ))

    print(f"private key : {private_path}   <- back it up, NEVER commit or share it")
    print(f"public key  : {public_path}   <- commit this, the app needs it")
    print(f"key id      : {key_id(key.public_key()).hex()}")


def cmd_encrypt(args):
    private_path = Path(args.private_key).expanduser()
    source = Path(args.input)
    target = Path(args.output)

    if inside_git_repo(private_path):
        print(f"warning: {private_path} is inside a git repository; "
              "make sure it is ignored and never committed", file=sys.stderr)
    if not source.is_file():
        fail(f"input not found: {source}")
    plaintext = source.read_bytes()
    if not plaintext.strip():
        fail("input file is empty")

    # The app only installs a list with a higher version than the one it has.
    if b"://" not in plaintext:  # a Base64 list
        plaintext = base64.b64decode(plaintext)
    lines = [l for l in plaintext.splitlines() if not l.startswith(b"# version:")]
    plaintext = b"\n".join([b"# version: %d" % int(time.time()), *lines]) + b"\n"

    private_key = load_private_key(private_path)
    blob = encrypt_bytes(private_key, plaintext)

    # Never write a file the app would reject.
    if decrypt_bytes(private_key.public_key(), blob) != plaintext:
        fail("self-check failed, nothing written")

    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(blob)
    public_path = Path(args.public_key)
    if not public_path.is_file() or public_der(load_public_key(public_path)) != public_der(private_key.public_key()):
        print(f"warning: {public_path} does not match this private key; "
              "the app will not be able to read the file", file=sys.stderr)
    print(f"wrote {target} ({len(blob)} bytes, key id {key_id(private_key.public_key()).hex()})")


def cmd_decrypt(args):
    public_key = load_public_key(Path(args.public_key))
    blob = Path(args.input).read_bytes()
    try:
        plaintext = decrypt_bytes(public_key, blob)
    except ValueError as exc:
        fail(str(exc))
    print("note: the public key is enough to read this file; it is not secret.", file=sys.stderr)
    if args.output:
        Path(args.output).write_bytes(plaintext)
    else:
        sys.stdout.buffer.write(plaintext)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)

    keygen = sub.add_parser("keygen", help="create the RSA key pair")
    keygen.add_argument("--bits", type=int, default=3072, choices=(2048, 3072, 4096))
    keygen.add_argument("--private-key", default=str(DEFAULT_PRIVATE_KEY))
    keygen.add_argument("--public-key", default=str(DEFAULT_PUBLIC_KEY))
    keygen.add_argument("--passphrase", action="store_true",
                        help="protect the private key with a passphrase (you must remember it)")
    keygen.add_argument("--no-passphrase", action="store_true", help=argparse.SUPPRESS)  # old flag, now the default
    keygen.add_argument("--force", action="store_true")
    keygen.set_defaults(func=cmd_keygen)

    encrypt = sub.add_parser("encrypt", help="plain default configs -> .enc")
    encrypt.add_argument("--in", dest="input", default=str(DEFAULT_PLAINTEXT))
    encrypt.add_argument("--out", dest="output", default=str(DEFAULT_ENCRYPTED))
    encrypt.add_argument("--private-key", default=str(DEFAULT_PRIVATE_KEY))
    encrypt.add_argument("--public-key", default=str(DEFAULT_PUBLIC_KEY))
    encrypt.set_defaults(func=cmd_encrypt)

    decrypt = sub.add_parser("decrypt", help=".enc -> plain text (public key only)")
    decrypt.add_argument("--in", dest="input", default=str(DEFAULT_ENCRYPTED))
    decrypt.add_argument("--out", dest="output")
    decrypt.add_argument("--public-key", default=str(DEFAULT_PUBLIC_KEY))
    decrypt.set_defaults(func=cmd_decrypt)

    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
