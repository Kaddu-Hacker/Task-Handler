"""Materialize the Actions secret only inside the runner's private temporary directory."""
import base64
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import textwrap

os.umask(0o077)
root = Path(os.environ["RUNNER_TEMP"])
bundle = json.loads(os.environ["BUNDLE"])
keystore = root / "task-handler.p12"
password_file = root / "task-handler.pass"

if "pkcs12" in bundle:
    keystore.write_bytes(base64.b64decode(bundle["pkcs12"], validate=True))
    password_file.write_text(bundle["password"])
else:
    password_file.write_text(secrets.token_hex(32))
    with tempfile.TemporaryDirectory(dir=root) as private:
        def pem(field, label):
            data = base64.b64decode(bundle[field], validate=True)
            lines = textwrap.wrap(base64.b64encode(data).decode(), 64)
            path = Path(private) / field
            path.write_text("\n".join([f"-----BEGIN {label}-----", *lines, f"-----END {label}-----", ""]))
            return path

        subprocess.run([
            "openssl", "pkcs12", "-export", "-name", "taskhandler",
            "-inkey", pem("pkcs8", "PRIVATE KEY"), "-in", pem("certificate", "CERTIFICATE"),
            "-out", keystore, "-passout", f"file:{password_file}",
        ], check=True)
