"""Validate on Apple Silicon macOS; produce a distribution only after notarization.

--test uses a local ad-hoc signature and produces a test-only ZIP.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import platform
import secrets
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parent.parent
DESKTOP = ROOT / "desktop"
CANDIDATE = DESKTOP / "release/mac-arm64-candidate/GetJobs-macOS-arm64-unsigned.zip"


def run(step, arguments, env=None):
    print(step, flush=True)
    result = subprocess.run([str(arg) for arg in arguments], env=env, capture_output=True, text=True)
    if result.returncode:
        # Tool errors can contain certificate/account details; never print raw output.
        raise RuntimeError(f"{step} failed (exit {result.returncode}); no distribution package was generated")
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", nargs="?", type=Path, default=CANDIDATE)
    parser.add_argument("--test", action="store_true", help="Local signature and native checks only; not for sharing")
    args = parser.parse_args()
    if sys.platform != "darwin" or platform.machine() != "arm64":
        raise RuntimeError("Requires an Apple Silicon macOS machine; Windows cannot run native signing and launch checks")
    if not args.candidate.is_file():
        raise RuntimeError("Build the unsigned candidate with desktop/build-mac.py first")
    if not shutil.which("node"):
        raise RuntimeError("The build machine needs Node.js 24")
    metadata = json.loads((args.candidate.parent / "build-info.json").read_text("utf-8"))
    with args.candidate.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != metadata.get("sha256"):
            raise RuntimeError("Candidate checksum does not match build-info.json")
    identity = os.environ.get("MAC_SIGN_IDENTITY", "")
    profile = os.environ.get("MAC_NOTARY_PROFILE", "")
    api_names = ("APPLE_API_KEY_BASE64", "APPLE_API_KEY_ID", "APPLE_API_ISSUER")
    if not args.test:
        if not identity.startswith("Developer ID Application: "):
            raise RuntimeError("Set MAC_SIGN_IDENTITY to an installed Developer ID Application certificate")
        if not profile and not all(os.environ.get(name) for name in api_names):
            raise RuntimeError("Set MAC_NOTARY_PROFILE or the three APPLE_API_* credentials for notarization")
        run("Check Apple notarization tool", ["xcrun", "--find", "notarytool"])
    (ROOT / "build").mkdir(exist_ok=True)
    keychain = None
    with tempfile.TemporaryDirectory(prefix="getjobs-mac-release-", dir=ROOT / "build") as temporary:
        staging = Path(temporary)
        app = staging / "GetJobs.app"
        env = dict(os.environ)
        try:
            if not args.test and env.get("MAC_CERTIFICATE_BASE64"):
                certificate = staging / "certificate.p12"
                certificate.write_bytes(base64.b64decode(env["MAC_CERTIFICATE_BASE64"], validate=True))
                certificate.chmod(0o600)
                keychain = staging / "signing.keychain-db"
                password = secrets.token_urlsafe(32)
                run("Create temporary signing keychain", ["security", "create-keychain", "-p", password, keychain])
                run("Configure temporary keychain", ["security", "set-keychain-settings", "-lut", "21600", keychain])
                run("Unlock temporary keychain", ["security", "unlock-keychain", "-p", password, keychain])
                run("Import distribution certificate", ["security", "import", certificate, "-k", keychain,
                    "-P", env.get("MAC_CERTIFICATE_PASSWORD", ""), "-T", "/usr/bin/codesign"])
                run("Allow codesign access", ["security", "set-key-partition-list", "-S", "apple-tool:,apple:,codesign:",
                    "-s", "-k", password, keychain])
                env["MAC_SIGN_KEYCHAIN"] = str(keychain)
                certificate.unlink()
            run("Extract candidate", ["ditto", "-x", "-k", args.candidate.resolve(), staging])
            run("Sign nested application and runtimes", ["node", DESKTOP / "sign-mac.mjs", app, *(["--test"] if args.test else [])], env)
            run("Verify complete code signature", ["codesign", "--verify", "--deep", "--strict", app])
            run("Run fresh-install desktop/browser smoke checks", ["node", DESKTOP / "smoke-mac.mjs", app], env)
            if not args.test:
                submission = staging / "notary-submission.zip"
                run("Prepare notarization upload", ["ditto", "-c", "-k", "--sequesterRsrc", "--keepParent", app, submission])
                if profile:
                    credentials = ["--keychain-profile", profile]
                else:
                    api_key = staging / "notary-key.p8"
                    api_key.write_bytes(base64.b64decode(env["APPLE_API_KEY_BASE64"], validate=True))
                    api_key.chmod(0o600)
                    credentials = ["--key", api_key, "--key-id", env["APPLE_API_KEY_ID"], "--issuer", env["APPLE_API_ISSUER"]]
                result = json.loads(run("Submit to Apple notarization", ["xcrun", "notarytool", "submit", submission,
                    *credentials, "--wait", "--output-format", "json"]))
                if result.get("status") != "Accepted":
                    raise RuntimeError("Apple did not accept notarization; no distribution package was generated")
                run("Staple notarization ticket for offline opening", ["xcrun", "stapler", "staple", app])
                run("Validate stapled ticket", ["xcrun", "stapler", "validate", app])
                run("Verify final signature", ["codesign", "--verify", "--deep", "--strict", app])
                run("Check Gatekeeper assessment", ["spctl", "--assess", "--type", "execute", app])
            # This allowlist keeps credentials and local data outside the delivered ZIP.
            payload = staging / "payload"
            payload.mkdir()
            app.rename(payload / "GetJobs.app")
            instructions = "README-macOS.md" if args.test else "README-macOS-release.md"
            shutil.copy2(DESKTOP / instructions, payload / "使用说明-macOS.md")
            metadata.update(macOSLaunchTested=True, signed=not args.test, adHocSigned=args.test, notarized=not args.test,
                distributionReady=not args.test, smokeTestMacOS=platform.mac_ver()[0], validation="native-offline-startup-browser-and-shutdown")
            metadata.pop("sha256", None)
            (payload / "build-info.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
            output = DESKTOP / "release" / ("mac-arm64-tested" if args.test else "mac-arm64-distribution")
            output.mkdir(parents=True, exist_ok=True)
            name = "GetJobs-macOS-arm64-test.zip" if args.test else "GetJobs-macOS-arm64.zip"
            package = output / name
            partial = output / (name + ".part")
            run("Create final ZIP", ["ditto", "-c", "-k", "--sequesterRsrc", payload, partial])
            partial.replace(package)
            with package.open("rb") as source:
                metadata["sha256"] = hashlib.file_digest(source, "sha256").hexdigest()
            (output / "build-info.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
            (output / "SHA256SUMS.txt").write_text(f'{metadata["sha256"]}  {name}\n', encoding="utf-8")
            print(f"{'TEST ONLY' if args.test else 'SIGNED AND NOTARIZED'}: {package}", flush=True)
        finally:
            if keychain:
                subprocess.run(["security", "delete-keychain", str(keychain)], capture_output=True)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(str(error) if isinstance(error, RuntimeError) else f"Mac release failed: {type(error).__name__}", file=sys.stderr)
        sys.exit(1)
