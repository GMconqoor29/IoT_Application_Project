"""Create a local AirSense CA and separate identities using OpenSSL 3."""
import argparse
import ipaddress
import os
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
OPENSSL = shutil.which("openssl") or r"C:\Program Files\Git\usr\bin\openssl.exe"
parser = argparse.ArgumentParser()
parser.add_argument("ip", type=ipaddress.IPv4Address)
parser.add_argument("--test-dir", type=Path, help="Isolated test PKI without firmware export")
parser.add_argument("--renew-server", action="store_true")
args = parser.parse_args()
os.umask(0o077)
base = args.test_dir or ROOT / ".mqtt-pki"
base.mkdir(exist_ok=True)
header = ROOT / "firmware/include/config/mqtt_identity.h"


def run(*args):
    subprocess.run([OPENSSL, *args], cwd=base, check=True, stdout=subprocess.DEVNULL)


def issue(folder, name, cn, usage, san=""):
    path = base / folder
    path.mkdir(exist_ok=True)
    shutil.copyfile(base / "ca.crt", path / "ca.crt")
    key = path / (name + ".key")
    cert = path / (name + ".crt")
    if not key.exists():
        run("genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", key)
    ext = path / "extensions.cnf"
    ext.write_text("basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n"
                   f"extendedKeyUsage={usage}\n{san}\n", encoding="ascii")
    run("req", "-new", "-key", key, "-subj", "/CN=" + cn, "-out", path / "request.csr")
    run("x509", "-req", "-in", path / "request.csr", "-CA", "ca.crt", "-CAkey", "ca.key",
        "-CAcreateserial", "-days", "365", "-extfile", ext, "-out", cert)
    run("verify", "-CAfile", "ca.crt", cert)


if not args.renew_server:
    if any(base.iterdir()) or (not args.test_dir and header.exists()):
        raise SystemExit("Refusing to overwrite existing identities. Use --renew-server for IP changes.")
    run("req", "-new", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256",
        "-nodes", "-keyout", "ca.key", "-out", "ca.crt", "-days", "1825", "-subj",
        "/CN=AirSense Local CA", "-addext", "basicConstraints=critical,CA:TRUE",
        "-addext", "keyUsage=critical,keyCertSign,cRLSign")
    for identity in ("backend", "AIRSENSE-001"):
        issue(identity, "client", identity, "clientAuth")
elif not (base / "ca.key").exists():
    raise SystemExit("Missing local CA")

issue("broker", "server", "mosquitto", "serverAuth",
      f"subjectAltName=DNS:mosquitto,DNS:localhost,IP:127.0.0.1,IP:{args.ip}")
if not args.test_dir:
    device = base / "AIRSENSE-001"
    data = f'#pragma once\n#define MQTT_BROKER_HOST "{args.ip}"\n'
    for symbol, filename in [("ROOT_CA", "ca.crt"), ("CLIENT_CERT", "client.crt"),
                             ("CLIENT_KEY", "client.key")]:
        pem = (device / filename).read_text(encoding="ascii")
        data += f'static constexpr char MQTT_{symbol}[] = R"PEM({pem})PEM";\n'
    header.write_bytes(data.encode("ascii"))
    print("Generated local credentials. Keep .mqtt-pki and mqtt_identity.h private.")
