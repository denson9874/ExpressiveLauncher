#!/usr/bin/env python3
"""Verify an immutable Expressive APK and write channel-specific release metadata.

Only Android's apksigner/aapt2 executables and Python's standard library are used.
The supplied baseline must be a previously delivered APK with the same package.
The first unified QA release upgrades the stable baseline in place; later QA uses its own feed.
Only explicit first-stable installation omits the baseline; selected QA provenance remains required.
No signing key is read and neither APK is modified.
"""

import sys

if sys.version_info < (3, 11):
    sys.exit("Python 3.11+ is required (this is %d.%d); run it with /opt/homebrew/bin/python3.14" % sys.version_info[:2])

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile


QA_PACKAGE = "dev.launcher.expressive.l3"
RELEASE_PACKAGE = "dev.launcher.expressive.l3"
LEGACY_CERTIFICATE_SHA256 = (
    "c14160306d5c059b3d119f15fb74e08c57cc272316e80b36e192c71dc9e4d0d2"
)
DEVELOPER_CERTIFICATE_SHA256 = (
    "2aa9f1bf3dbd2d5bd27ad7516f1caf1b8a18e15f6d59858a37282784bb2acba7"
)
EXPECTED_CERTIFICATE_SHA256 = LEGACY_CERTIFICATE_SHA256
TRUSTED_CERTIFICATES_SHA256 = (
    LEGACY_CERTIFICATE_SHA256,
    DEVELOPER_CERTIFICATE_SHA256,
)


# Expressive Core (XDA-021): Play Protect's enhanced fraud protection blocks browser-installed apps
# that declare these, so a Core APK must not contain any of them.
CORE_FORBIDDEN_PERMISSIONS = (
    "android.permission.BIND_ACCESSIBILITY_SERVICE",
    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_SMS",
)
VARIANTS = ("full", "core")
# Android 17 classes the app reaches only by reflection. R8 merges lambdas and moves class constants
# ahead of the shared switch, so a literal one crashes unrelated code on older Android (5.0.5-5.0.9).
ANDROID_17_ONLY_CLASSES = ("android/window/TaskSnapshotListener", "android/window/TaskSnapshot")
APKSIGNER_MIN_SDK_VERSION = "21"
REQUIRED_SIGNATURE_SCHEMES = (
    ("v1", r"^Verified using v1 scheme \(JAR signing\):\s*(true|false)\s*$"),
    ("v2", r"^Verified using v2 scheme \(APK Signature Scheme v2\):\s*(true|false)\s*$"),
    ("v3", r"^Verified using v3 scheme \(APK Signature Scheme v3\):\s*(true|false)\s*$"),
)


class VerificationError(ValueError):
    """An APK or tool result does not meet the QA release contract."""


def parse_badging(output):
    """Read only the unambiguous package record and application debug marker."""
    packages = re.findall(r"^package: (.+)$", output, re.MULTILINE)
    if len(packages) != 1:
        raise VerificationError("aapt2 must report exactly one package record")
    fields = re.findall(r"(?:^|\s)([A-Za-z][A-Za-z0-9]*)='([^']*)'", packages[0])
    identity = {}
    for key in ("name", "versionCode", "versionName"):
        values = [value for field, value in fields if field == key]
        if len(values) != 1 or not values[0]:
            raise VerificationError("aapt2 package record has missing or duplicate " + key)
        identity[key] = values[0]
    if not re.fullmatch(r"[0-9]+", identity["versionCode"]):
        raise VerificationError("aapt2 versionCode is not a positive integer")
    code = int(identity["versionCode"])
    if not 1 <= code <= 2_100_000_000:
        raise VerificationError("aapt2 versionCode is outside the Android release range")
    if not re.search(r"^application:\s", output, re.MULTILINE):
        raise VerificationError("aapt2 output is missing the application record")
    return {
        "packageName": identity["name"],
        "versionCode": code,
        "versionName": identity["versionName"],
        "debuggable": bool(re.search(r"^application-debuggable(?:\s|$)", output, re.MULTILINE)),
    }


def parse_signing_info(output):
    """Parse apksigner verify output, supporting unrotated and v3.1-rotated single-signer APKs."""
    if not re.search(r"^Verifies\s*$", output, re.MULTILINE):
        raise VerificationError("apksigner did not report a verified signature")
    for scheme, pattern in REQUIRED_SIGNATURE_SCHEMES:
        results = re.findall(pattern, output, re.MULTILINE)
        if results != ["true"]:
            found = results[0] if len(results) == 1 else (",".join(results) or "missing")
            raise VerificationError(f"APK must verify with signature scheme {scheme} (got {found})")
    v31_results = re.findall(
        r"^Verified using v3\.1 scheme \(APK Signature Scheme v3\.1\):\s*(true|false)\s*$",
        output,
        re.MULTILINE,
    )
    v31_verified = v31_results == ["true"]
    counts = re.findall(r"^Number of signers:\s*(\d+)\s*$", output, re.MULTILINE)
    if counts != ["1"]:
        raise VerificationError("QA APK must have exactly one signer")
    matches = re.findall(
        r"^(?:Signer #([1-9][0-9]*)|V([1-4](?:\.\d+)?) Signer(?: #([1-9][0-9]*))?)"
        r":\s*(?:\(([^)]*)\)\s*)?certificate SHA-256 digest:\s*([0-9a-fA-F:]+)\s*$",
        output,
        re.MULTILINE,
    )
    fingerprints = []
    by_scheme = {}
    for legacy_index, scheme_ver, scheme_index, sdk_range, digest in matches:
        if (legacy_index or scheme_index or "1") != "1":
            raise VerificationError("QA APK reports more than one signer")
        normalized = digest.replace(":", "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", normalized):
            raise VerificationError("apksigner returned an invalid certificate SHA-256")
        if normalized not in fingerprints:
            fingerprints.append(normalized)
        if scheme_ver:
            by_scheme[scheme_ver] = (normalized, sdk_range or "")
    if len(fingerprints) == 1:
        cert = fingerprints[0]
        return {"certificateSha256": cert, "certificateLineage": [cert], "rotated": False}
    if (
        v31_verified
        and "3.1" in by_scheme
        and "3.0" in by_scheme
        and set(by_scheme.keys()) <= {"3.0", "3.1"}
    ):
        v31_cert, v31_range = by_scheme["3.1"]
        v30_cert, v30_range = by_scheme["3.0"]
        if "minSdkVersion=" in v31_range and "minSdkVersion=" in v30_range and v31_cert != v30_cert:
            return {
                "certificateSha256": v31_cert,
                "certificateLineage": [v30_cert, v31_cert],
                "rotated": True,
            }
    raise VerificationError("apksigner must report one unambiguous signing certificate")


def parse_signer(output):
    """Return the active signing certificate SHA-256 digest from apksigner verify output."""
    return parse_signing_info(output)["certificateSha256"]


def parse_lineage(output):
    """Parse ordered signing certificate SHA-256 digests from apksigner lineage --print-certs."""
    matches = re.findall(
        r"^Signer #([1-9][0-9]*) in lineage certificate SHA-256 digest:\s*([0-9a-fA-F:]+)\s*$",
        output,
        re.MULTILINE,
    )
    if len(matches) < 2:
        raise VerificationError("apksigner lineage did not report at least two certificates")
    lineage = []
    for expected_idx, (idx_str, digest) in enumerate(matches, start=1):
        if int(idx_str) != expected_idx:
            raise VerificationError("apksigner lineage signers are out of order")
        normalized = digest.replace(":", "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", normalized):
            raise VerificationError("apksigner lineage returned an invalid certificate SHA-256")
        lineage.append(normalized)
    return lineage


def file_digest(path):
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            size += len(chunk)
            digest.update(chunk)
    if not size:
        raise VerificationError("APK is empty: " + str(path))
    return size, digest.hexdigest()


def run_tool(executable, *arguments):
    try:
        result = subprocess.run(
            [str(executable), *map(str, arguments)],
            capture_output=True,
            text=True,
            errors="replace",  # dexdump prints raw strings from the dex, which are not always UTF-8
            timeout=120,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        raise VerificationError("Could not run " + executable.name + ": " + str(error)) from error
    if result.returncode:
        detail = (result.stderr or result.stdout).strip()[-2000:]
        raise VerificationError(
            f"{executable.name} failed (exit {result.returncode}): {detail or 'no diagnostic output'}"
        )
    return result.stdout


def inspect_apk(apk, build_tools):
    if not apk.is_file():
        raise VerificationError("APK does not exist or is not a regular file: " + str(apk))
    before = file_digest(apk)
    signing_info = parse_signing_info(
        run_tool(
            build_tools / "apksigner",
            "verify",
            "--verbose",
            "--print-certs",
            "--min-sdk-version",
            APKSIGNER_MIN_SDK_VERSION,
            apk,
        )
    )
    lineage = signing_info["certificateLineage"]
    if signing_info["rotated"]:
        lineage = parse_lineage(
            run_tool(
                build_tools / "apksigner",
                "lineage",
                "--print-certs",
                "--in",
                apk,
            )
        )
        if lineage[-1] != signing_info["certificateSha256"]:
            raise VerificationError("APK v3.1 signer does not match the newest lineage certificate")
        for ancestor in signing_info["certificateLineage"]:
            if ancestor not in lineage:
                raise VerificationError("APK v3.0 signer is missing from the verified signing lineage")
    identity = parse_badging(run_tool(build_tools / "aapt2", "dump", "badging", apk))
    if file_digest(apk) != before:
        raise VerificationError("APK changed while being verified: " + str(apk))
    return {
        "fileName": apk.name,
        **identity,
        "sizeBytes": before[0],
        "sha256": before[1],
        "certificateSha256": signing_info["certificateSha256"],
        "certificateLineage": lineage,
        "signatureVerified": True,
    }


def verify_feed_bundle(apk, candidate, build_tools):
    """Verify the installable helper retained inside launcher releases starting with code 10."""
    names = ("assets/expressive-feed/metadata.json", "assets/expressive-feed/ExpressiveFeed.apk")
    try:
        with zipfile.ZipFile(apk) as archive:
            for name, limit in zip(names, (16 * 1024, 64 * 1024 * 1024)):
                entries = [entry for entry in archive.infolist() if entry.filename == name]
                if len(entries) != 1 or not 0 < entries[0].file_size <= limit:
                    raise VerificationError("Missing, duplicate or oversized bundled Discover asset: " + name)
            metadata = json.loads(archive.read(names[0]), object_pairs_hook=unique_json_fields)
            helper_bytes = archive.read(names[1])
    except (OSError, zipfile.BadZipFile, ValueError, KeyError) as error:
        raise VerificationError("Cannot read the bundled Discover support: " + str(error)) from error
    required = {"schemaVersion", "packageName", "versionCode", "versionName", "sizeBytes", "sha256", "fileName"}
    if not isinstance(metadata, dict) or set(metadata) != required:
        raise VerificationError("Bundled Discover metadata has unexpected fields")
    expected = {
        "schemaVersion": 1, "packageName": "dev.launcher.expressive.feed",
        "versionCode": candidate["versionCode"], "versionName": candidate["versionName"],
        "sizeBytes": len(helper_bytes), "sha256": hashlib.sha256(helper_bytes).hexdigest(),
        "fileName": "ExpressiveFeed.apk",
    }
    if metadata != expected or any(type(metadata[key]) is not int for key in ("schemaVersion", "versionCode", "sizeBytes")):
        raise VerificationError("Bundled Discover metadata differs from its bytes or launcher version")
    with tempfile.TemporaryDirectory(prefix="expressive-feed-verify-") as temporary:
        helper = Path(temporary) / "ExpressiveFeed.apk"
        helper.write_bytes(helper_bytes)
        identity = inspect_apk(helper, build_tools)
        if any(identity[key] != expected[key] for key in ("packageName", "versionCode", "versionName", "sizeBytes", "sha256")):
            raise VerificationError("Bundled Discover APK identity differs from its metadata")
        if identity["certificateSha256"] != candidate["certificateSha256"]:
            raise VerificationError("Bundled Discover support is not signed by the launcher signer")
        if not identity["debuggable"]:
            raise VerificationError("Bundled Discover support cannot connect to Google's overlay")
        manifest = run_tool(build_tools / "aapt2", "dump", "xmltree", helper, "--file", "AndroidManifest.xml")
        if re.search(r"^\s*E: (?:activity|activity-alias|provider|receiver)(?:\s|$)", manifest, re.MULTILINE):
            raise VerificationError("Bundled Discover support must remain a service-only package")
        if len(re.findall(r"^\s*E: service(?:\s|$)", manifest, re.MULTILINE)) != 1:
            raise VerificationError("Bundled Discover support must contain exactly one service")
    return {**identity, "bundled": True, "signerMatches": True, "serviceOnly": True}


def verify_core_manifest(apk, build_tools):
    """A Core APK must declare no accessibility service, notification listener or SMS access."""
    manifest = run_tool(build_tools / "aapt2", "dump", "xmltree", apk, "--file", "AndroidManifest.xml")
    if not re.search(r"^\s*E: application(?:\s|$)", manifest, re.MULTILINE):
        raise VerificationError("Core manifest dump is missing the application element")
    found = sorted(name for name in CORE_FORBIDDEN_PERMISSIONS if '"' + name + '"' in manifest)
    if found:
        raise VerificationError("Core APK declares services or permissions Play Protect blocks: " + ", ".join(found))
    return {"forbiddenDeclarations": [], "checked": list(CORE_FORBIDDEN_PERMISSIONS)}


def verify_no_android_17_class_literals(apk, build_tools):
    """The shipped dex must not load Android 17-only classes as constants; see ANDROID_17_ONLY_CLASSES."""
    dex = run_tool(build_tools / "dexdump", "-d", apk)
    if "const-" not in dex:
        raise VerificationError("dexdump output has no instructions to check")
    found = sorted({name for name in ANDROID_17_ONLY_CLASSES
                    if re.search(r"const-class v\d+, L" + re.escape(name) + ";", dex)})
    if found:
        raise VerificationError("APK uses Android 17-only classes as constants, which crashes older Android: "
                                + ", ".join(found))
    return {"checked": list(ANDROID_17_ONLY_CLASSES)}


def unique_json_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise VerificationError("Duplicate Discover metadata field: " + key)
        result[key] = value
    return result


def verify_qa(apk, baseline_apk, version_name, version_code, build_tools, channel='qa',
              bootstrap_stable=False, qa_metadata=None, source_revision=None, validation_only=False,
              variant='full'):
    if channel not in ('qa', 'release'):
        raise VerificationError('Unknown distribution channel')
    if variant not in VARIANTS:
        raise VerificationError('Unknown build variant')
    if variant == 'core' and channel != 'qa':
        raise VerificationError('Expressive Core is published only to QA')
    if channel == 'qa' and (bootstrap_stable or qa_metadata is not None or validation_only):
        raise VerificationError('Stable verification flags cannot be used for QA')
    if bootstrap_stable and baseline_apk is not None:
        raise VerificationError('First stable install must not claim a prior baseline')
    if not bootstrap_stable and baseline_apk is None:
        raise VerificationError('A previously delivered baseline APK is required')
    if channel == 'release':
        if isinstance(qa_metadata, Path):
            qa_metadata = json.loads(qa_metadata.read_text())
        trusted_qa_packages = {QA_PACKAGE}
        if isinstance(qa_metadata, dict) and str(qa_metadata.get('versionName', '')).startswith('1.'):
            trusted_qa_packages.add(QA_PACKAGE + '.debug')
        if (not isinstance(qa_metadata, dict) or qa_metadata.get('channel') != 'qa' or
                qa_metadata.get('packageName') not in trusted_qa_packages or qa_metadata.get('signatureVerified') is not True or
                qa_metadata.get('debuggable') is not False or
                qa_metadata.get('certificateSha256') not in TRUSTED_CERTIFICATES_SHA256 or
                not re.fullmatch(r'[0-9a-f]{40}', str(qa_metadata.get('sourceRevision', ''))) or
                not re.fullmatch(r'[0-9a-f]{64}', str(qa_metadata.get('sha256', '')))):
            raise VerificationError('Stable verification requires trusted signed QA metadata from preparation')
        if (qa_metadata.get('versionName') != version_name or type(qa_metadata.get('versionCode')) is not int or
                qa_metadata['versionCode'] != version_code):
            raise VerificationError('Stable version must exactly match the selected QA version')
        if not re.fullmatch(r'[0-9a-f]{40}', source_revision or ''):
            raise VerificationError('Stable source revision must be a full commit SHA')
        if qa_metadata.get('sourceRevision') != source_revision and not validation_only:
            raise VerificationError('Stable source must exactly match the selected QA source')
    if not version_name or not 1 <= version_code <= 2_100_000_000:
        raise VerificationError("Expected versionName must be nonempty and versionCode must be 1..2100000000")
    for name in ("apksigner", "aapt2", "dexdump"):
        executable = build_tools / name
        if not executable.is_file() or not os.access(executable, os.X_OK):
            raise VerificationError("Missing executable Android build tool: " + str(executable))

    candidate = inspect_apk(apk, build_tools)
    baseline = inspect_apk(baseline_apk, build_tools) if baseline_apk is not None else None
    artifacts = [(apk, candidate)] + ([(baseline_apk, baseline)] if baseline is not None else [])
    package = QA_PACKAGE if channel == 'qa' else RELEASE_PACKAGE
    for label, artifact in [("Candidate", candidate)] + ([("Baseline", baseline)] if baseline is not None else []):
        if artifact["packageName"] != package:
            raise VerificationError(f"{label} package must be {package}; got {artifact['packageName']}")
        if artifact["debuggable"]:
            variant = 'Qa' if channel == 'qa' else 'Release'
            raise VerificationError(f"{label} APK is debuggable; deliver the release-signed {variant} variant")
        if artifact["certificateSha256"] not in TRUSTED_CERTIFICATES_SHA256:
            signer_channel = 'QA' if channel == 'qa' else 'release'
            raise VerificationError(f"{label} signing certificate does not match the durable Expressive {signer_channel} signer")
    if baseline is not None and baseline["certificateSha256"] not in candidate.get("certificateLineage", [candidate["certificateSha256"]]):
        raise VerificationError("Candidate signing certificate differs from the delivered baseline")
    if candidate["versionName"] != version_name or candidate["versionCode"] != version_code:
        raise VerificationError(
            f"Candidate version is {candidate['versionName']}/code{candidate['versionCode']}; "
            f"expected {version_name}/code{version_code}"
        )
    if baseline is not None and candidate["versionCode"] <= baseline["versionCode"]:
        raise VerificationError("Candidate versionCode must be strictly newer than the delivered baseline")

    feed = verify_feed_bundle(apk, candidate, build_tools) if candidate["versionCode"] >= 10 else None
    verify_no_android_17_class_literals(apk, build_tools)
    core = verify_core_manifest(apk, build_tools) if variant == 'core' else None

    # Recheck both files after all tool calls, including time spent inspecting the baseline.
    for path, artifact in artifacts:
        if file_digest(path) != (artifact["sizeBytes"], artifact["sha256"]):
            raise VerificationError("APK changed before metadata could be written: " + str(path))
    return {
        "schemaVersion": 1,
        "channel": channel,
        **candidate,
        **({"googleDiscoverSupport": feed} if feed is not None else {}),
        **({"variant": "core", "coreManifest": core} if core is not None else {}),
        "baseline": {**baseline, "candidateIsNewer": True, "signerMatches": True} if baseline is not None else None,
        **({'baselineMode': 'first-stable-install' if bootstrap_stable else 'quiesced-upgrade',
            'stableBootstrap': bootstrap_stable, 'sourceRevision': source_revision,
            'validationOnly': validation_only,
            'selectedQa': {key: qa_metadata[key] for key in ('sourceRevision', 'versionName', 'versionCode', 'sha256')}}
           if channel == 'release' else {}),
    }


def write_metadata(output, metadata):
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=output.parent, delete=False) as target:
            temporary = Path(target.name)
            json.dump(metadata, target, indent=2, sort_keys=True)
            target.write("\n")
        temporary.replace(output)
    finally:
        if temporary is not None and temporary.exists():
            temporary.unlink()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--baseline-apk", type=Path)
    parser.add_argument('--channel', choices=('qa', 'release'), default='qa')
    parser.add_argument('--bootstrap-stable', action='store_true')
    parser.add_argument('--qa-metadata', type=Path)
    parser.add_argument('--source-revision')
    parser.add_argument('--validation-only', action='store_true')
    parser.add_argument('--variant', choices=VARIANTS, default='full')
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--build-tools", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        protected = [path for path in [args.apk, args.baseline_apk, args.qa_metadata,
                                      args.build_tools / "apksigner", args.build_tools / "aapt2"] if path is not None]
        for path in protected:
            if args.output.resolve() == path.resolve() or (
                args.output.exists() and path.exists() and args.output.samefile(path)
            ):
                raise VerificationError("Metadata output must not overwrite an APK or Android build tool")
        metadata = verify_qa(args.apk, args.baseline_apk, args.version_name, args.version_code, args.build_tools,
                             args.channel, args.bootstrap_stable, args.qa_metadata, args.source_revision, args.validation_only,
                             args.variant)
        write_metadata(args.output, metadata)
    except (VerificationError, OSError, json.JSONDecodeError) as error:
        print("QA verification failed: " + str(error), file=sys.stderr)
        return 1
    print(f"Verified {metadata['channel']} {metadata['versionName']}/code{metadata['versionCode']}: "
          f"{metadata['sizeBytes']} bytes, SHA-256 {metadata['sha256']}")
    print("Metadata: " + str(args.output))
    return 0


if __name__ == "__main__":
    sys.exit(main())
