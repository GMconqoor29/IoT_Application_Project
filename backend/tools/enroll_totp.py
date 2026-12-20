"""Enroll an administrator locally without sending the seed through HTTP."""
import argparse
import base64
import getpass
import hashlib
import hmac
import os
from pathlib import Path
import secrets
import sys
import time


def code(key, step):
    digest = hmac.digest(key, step.to_bytes(8, "big"), "sha1")
    offset = digest[-1] & 15
    value = int.from_bytes(digest[offset:offset + 4], "big") & 0x7fffffff
    return f"{value % 1000000:06d}"


def enroll(directory, username):
    name = username.strip().lower()
    if not name or len(name) > 128:
        raise SystemExit("Invalid username")
    path = directory / (hashlib.sha256(name.encode()).hexdigest() + ".key")
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    if path.exists():
        raise SystemExit("Already enrolled. Existing key was not changed.")
    key = secrets.token_bytes(20)
    print("Add a time-based account in your authenticator (SHA1, six digits, 30 seconds).")
    print("Private setup key:", base64.b32encode(key).decode("ascii"))
    supplied = getpass.getpass("Enter the current six-digit code to confirm: ").strip()
    step = int(time.time()) // 30
    if not supplied.isascii() or not any(
        hmac.compare_digest(supplied, code(key, t)) for t in (step, step - 1)
    ):
        raise SystemExit("Invalid code. Nothing saved. Remove this entry and retry.")
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as out:
        out.write(key)
    print("Enrolled. Use the next code to sign in.")


if __name__ == "__main__":
    if not sys.stdin.isatty() or not sys.stdout.isatty():
        raise SystemExit("Use a private interactive terminal without redirection.")
    parser = argparse.ArgumentParser()
    parser.add_argument("username")
    args = parser.parse_args()
    default = Path(__file__).resolve().parents[1] / "secrets" / "totp"
    enroll(Path(os.environ.get("TOTP_DIR", default)), args.username)
