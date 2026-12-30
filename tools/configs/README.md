# Default configs: encrypt / decrypt

The default server configs are not committed or shipped as plain text. They are stored as
`app/src/main/assets/default_configs.enc`, produced by `tools/configs/meow_crypt.py`, and the app opens
them with the public key in `app/src/main/assets/defaults_public_key.pem`.

**What this gives you:** only the owner of the private key can create a file the app accepts, any
modification is detected, and the configs are not readable in the repository or by unzipping the APK.
**What it does not give you:** secrecy. The public key is in the app and the repository, so anyone
who wants to can decrypt the file (`meow_crypt.py decrypt`). Do not rely on it for secrets that must
stay secret.

## One-time setup

```sh
pip install cryptography
tools/configs/meow_crypt.py keygen        # no questions asked; private key goes to ~/.meow-keys/
git add app/src/main/assets/defaults_public_key.pem
```

The private key has **no passphrase**, so there is nothing to forget. It is stored with mode 600 in a
700 folder; keep your disk encrypted and back the file up somewhere safe (a password manager works
well: paste the contents of `~/.meow-keys/defaults_private.pem` into a secure note). It is never
written inside the repository (the tool refuses) and `.gitignore` blocks `*_private*.pem`. Losing it
means you can no longer update the file for existing builds; leaking it means anyone can forge a
valid file. If you prefer a passphrase, run `keygen --passphrase`.

## Every time the configs change

```sh
# plain text lives OUTSIDE assets, so it can never be packaged:
$EDITOR tools/private/default_configs.txt
tools/configs/meow_crypt.py encrypt       # -> app/src/main/assets/default_configs.enc
git add app/src/main/assets/default_configs.enc
```

The build fails if `app/src/main/assets/default_configs.txt` exists, so plain text cannot slip into an APK.

## Rotating the key

`keygen --force` creates a new pair. Re-run `encrypt` and ship an app update that includes the new
public key; an app with the old key rejects files made with the new one (the file carries a key id).
