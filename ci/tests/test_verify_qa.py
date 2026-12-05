"""Release-contract regressions; Android tool responses are boundary fixtures."""

import contextlib
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location("verify_qa", Path(__file__).parents[1] / "verify_qa.py")
verify = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verify)
CERT = verify.EXPECTED_CERTIFICATE_SHA256


def badging(code=9, version="1.0.8", package=verify.QA_PACKAGE, debug=False):
    return (
        f"package: name='{package}' versionCode='{code}' versionName='{version}' compileSdkVersion='37'\n"
        "minSdkVersion:'37'\ntargetSdkVersion:'37'\n"
        "application: label='Expressive Launcher L3' icon='res/s31.xml'\n"
        + ("application-debuggable\n" if debug else "")
    )


def signing(cert=CERT, count=1, label="V2 Signer", v1=True, v2=True, v3=True):
    lines = ["Verifies"]
    if v1 is not None:
        lines.append(f"Verified using v1 scheme (JAR signing): {'true' if v1 else 'false'}")
    if v2 is not None:
        lines.append(f"Verified using v2 scheme (APK Signature Scheme v2): {'true' if v2 else 'false'}")
    if v3 is not None:
        lines.append(f"Verified using v3 scheme (APK Signature Scheme v3): {'true' if v3 else 'false'}")
    lines.extend([
        f"Number of signers: {count}",
        f"{label}: certificate SHA-256 digest: {cert}",
        f"{label}: public key SHA-256 digest: {'b' * 64}",
    ])
    return "\n".join(lines) + "\n"


class ParserTests(unittest.TestCase):
    def test_current_build_tools_output(self):
        self.assertEqual(CERT, verify.parse_signer(signing()))
        self.assertEqual(
            {"packageName": verify.QA_PACKAGE, "versionCode": 9, "versionName": "1.0.8", "debuggable": False},
            verify.parse_badging(badging()),
        )

    def test_legacy_signer_label_and_colon_delimited_uppercase(self):
        colon_digest = ":".join(CERT[i:i + 2] for i in range(0, 64, 2)).upper()
        self.assertEqual(CERT, verify.parse_signer(signing(colon_digest, label="Signer #1")))

    def test_multiple_signature_schemes_with_same_certificate(self):
        output = (
            "Verifies\n"
            "Verified using v1 scheme (JAR signing): true\n"
            "Verified using v2 scheme (APK Signature Scheme v2): true\n"
            "Verified using v3 scheme (APK Signature Scheme v3): true\n"
            "Number of signers: 1\n"
            f"V1 Signer: certificate SHA-256 digest: {CERT}\n"
            f"V2 Signer: certificate SHA-256 digest: {CERT}\n"
            f"V3 Signer: certificate SHA-256 digest: {CERT}\n"
        )
        self.assertEqual(CERT, verify.parse_signer(output))

    def test_multiple_signers_rejected_even_if_same_certificate(self):
        with self.assertRaisesRegex(verify.VerificationError, "exactly one signer"):
            verify.parse_signer(signing(count=2))
        with self.assertRaisesRegex(verify.VerificationError, "more than one signer"):
            verify.parse_signer(signing() + f"Signer #2: certificate SHA-256 digest: {CERT}\n")

    def test_missing_or_false_v1_v2_v3_signature_schemes_rejected(self):
        cases = (
            ("v1", signing(v1=False)),
            ("v2", signing(v2=False)),
            ("v3", signing(v3=False)),
            ("v1", signing(v1=None)),
            ("v2", signing(v2=None)),
            ("v3", signing(v3=None)),
        )
        for scheme, output in cases:
            with self.subTest(scheme=scheme, output=output):
                with self.assertRaisesRegex(verify.VerificationError, f"signature scheme {scheme}"):
                    verify.parse_signer(output)

    def test_unverified_missing_malformed_and_ambiguous_certificates_rejected(self):
        for output in (
            signing().replace("Verifies\n", ""),
            "Verifies\nNumber of signers: 1\n",
            signing("abcd"),
            signing() + f"V3 Signer: certificate SHA-256 digest: {'a' * 64}\n",
        ):
            with self.subTest(output=output), self.assertRaises(verify.VerificationError):
                verify.parse_signer(output)

    def test_badging_fails_closed_for_missing_ambiguous_or_invalid_identity(self):
        for output in (
            "", badging() + badging(), badging().replace("versionName='1.0.8'", ""),
            badging().replace("versionCode='9'", "versionCode='9' versionCode='10'"),
            badging(code="9x"), badging(code=0), badging(code=2_100_000_001),
            badging().replace("application: ", "missing: "),
        ):
            with self.subTest(output=output), self.assertRaises(verify.VerificationError):
                verify.parse_badging(output)


class ReleaseContractTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.apk = self.root / "candidate.apk"
        self.baseline = self.root / "delivered-1.0.7.apk"
        self.apk.write_bytes(b"immutable candidate bytes")
        self.baseline.write_bytes(b"previously delivered baseline bytes")
        self.tools = self.root / "build-tools"
        self.tools.mkdir()
        for name in ("apksigner", "aapt2", "dexdump"):
            tool = self.tools / name
            tool.write_text("fixture executable")
            tool.chmod(0o700)
        self.responses = {
            ("apksigner", self.apk.name): signing(),
            ("aapt2", self.apk.name): badging(),
            ("apksigner", self.baseline.name): signing(label="Signer #1"),
            ("aapt2", self.baseline.name): badging(8, "1.0.7"),
            ("dexdump", self.apk.name): "|0002: const-class v0, Landroid/view/View; // type@0001\n",
        }
        self.commands = []

    def run_fixture(self, command, **kwargs):
        self.commands.append(command)
        self.assertEqual(120, kwargs["timeout"])
        self.assertFalse(kwargs["check"])
        return subprocess.CompletedProcess(command, 0, self.responses[(Path(command[0]).name, Path(command[-1]).name)], "")

    def verify_candidate(self):
        with patch.object(verify.subprocess, "run", side_effect=self.run_fixture):
            return verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)

    def test_success_metadata_hashes_and_real_tool_argument_contract(self):
        metadata = self.verify_candidate()
        self.assertEqual("qa", metadata["channel"])
        self.assertEqual(1, metadata["schemaVersion"])
        self.assertEqual(9, metadata["versionCode"])
        self.assertEqual(CERT, metadata["certificateSha256"])
        self.assertEqual(len(b"immutable candidate bytes"), metadata["sizeBytes"])
        self.assertEqual(hashlib.sha256(b"immutable candidate bytes").hexdigest(), metadata["sha256"])
        self.assertTrue(metadata["baseline"]["candidateIsNewer"])
        self.assertTrue(metadata["baseline"]["signerMatches"])
        self.assertEqual(8, metadata["baseline"]["versionCode"])
        self.assertEqual(
            ["verify", "--verbose", "--print-certs", "--min-sdk-version", "21"],
            self.commands[0][1:-1],
        )
        self.assertEqual(["dump", "badging"], self.commands[1][1:-1])
        self.assertEqual(b"immutable candidate bytes", self.apk.read_bytes())
        self.assertEqual(b"previously delivered baseline bytes", self.baseline.read_bytes())

    def test_wrong_candidate_or_baseline_package_rejected(self):
        for path in (self.apk, self.baseline):
            with self.subTest(path=path), patch.dict(self.responses, {("aapt2", path.name): badging(package="dev.launcher.expressive.l3.debug")}):
                with self.assertRaisesRegex(verify.VerificationError, "package must be"):
                    self.verify_candidate()

    def test_debuggable_candidate_or_baseline_rejected(self):
        for path in (self.apk, self.baseline):
            with self.subTest(path=path), patch.dict(self.responses, {("aapt2", path.name): badging(debug=True)}):
                with self.assertRaisesRegex(verify.VerificationError, "debuggable"):
                    self.verify_candidate()

    def test_wrong_candidate_or_baseline_certificate_rejected(self):
        for path in (self.apk, self.baseline):
            with self.subTest(path=path), patch.dict(self.responses, {("apksigner", path.name): signing("a" * 64)}):
                with self.assertRaisesRegex(verify.VerificationError, "durable Expressive QA signer"):
                    self.verify_candidate()

    def test_both_wrong_certificates_cannot_establish_a_new_trusted_baseline(self):
        self.responses[("apksigner", self.apk.name)] = signing("a" * 64)
        self.responses[("apksigner", self.baseline.name)] = signing("a" * 64)
        with self.assertRaisesRegex(verify.VerificationError, "durable Expressive QA signer"):
            self.verify_candidate()

    def test_wrong_expected_version_and_non_newer_candidate_rejected(self):
        for output in (badging(code=10), badging(version="1.0.9")):
            with self.subTest(output=output), patch.dict(self.responses, {("aapt2", self.apk.name): output}):
                with self.assertRaisesRegex(verify.VerificationError, "expected 1.0.8/code9"):
                    self.verify_candidate()
        for baseline_code in (9, 10):
            with self.subTest(code=baseline_code), patch.dict(self.responses, {("aapt2", self.baseline.name): badging(code=baseline_code)}):
                with self.assertRaisesRegex(verify.VerificationError, "strictly newer"):
                    self.verify_candidate()

    def test_signature_tool_failure_is_never_accepted_as_metadata(self):
        with patch.object(verify.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, signing(), "DOES NOT VERIFY")):
            with self.assertRaisesRegex(verify.VerificationError, "DOES NOT VERIFY"):
                verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)

    def test_candidate_missing_required_signing_scheme_fails_qa(self):
        for scheme, kwargs in (("v1", {"v1": False}), ("v2", {"v2": False}), ("v3", {"v3": False})):
            with self.subTest(scheme=scheme), patch.dict(
                self.responses,
                {("apksigner", self.apk.name): signing(**kwargs)},
            ):
                with self.assertRaisesRegex(verify.VerificationError, f"signature scheme {scheme}"):
                    self.verify_candidate()

    def test_candidate_mutation_during_baseline_inspection_rejected(self):
        def mutate(command, **kwargs):
            result = self.run_fixture(command, **kwargs)
            if Path(command[-1]) == self.baseline:
                self.apk.write_bytes(b"changed after verification")
            return result
        with patch.object(verify.subprocess, "run", side_effect=mutate):
            with self.assertRaisesRegex(verify.VerificationError, "changed before metadata"):
                verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)

    def cli_arguments(self, output):
        return ["--apk", str(self.apk), "--baseline-apk", str(self.baseline),
                "--version-name", "1.0.8", "--version-code", "9", "--build-tools", str(self.tools),
                "--output", str(output)]

    def test_cli_writes_json_only_after_success(self):
        output = self.root / "metadata" / "qa.json"
        with patch.object(verify.subprocess, "run", side_effect=self.run_fixture), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, verify.main(self.cli_arguments(output)))
        metadata = json.loads(output.read_text())
        self.assertEqual(CERT, metadata["certificateSha256"])
        self.assertFalse(metadata["debuggable"])
        rejected = self.root / "rejected.json"
        self.responses[("aapt2", self.apk.name)] = badging(debug=True)
        with patch.object(verify.subprocess, "run", side_effect=self.run_fixture), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(1, verify.main(self.cli_arguments(rejected)))
        self.assertFalse(rejected.exists())

    def test_output_cannot_replace_apk_or_hard_link_to_apk(self):
        link = self.root / "linked-output.json"
        link.hardlink_to(self.apk)
        for output in (self.apk, self.baseline, link, self.tools / "apksigner"):
            with self.subTest(output=output), contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(1, verify.main(self.cli_arguments(output)))
        self.assertEqual(b"immutable candidate bytes", self.apk.read_bytes())


class Android17ClassLiteralTests(unittest.TestCase):
    setUp = ReleaseContractTests.setUp
    run_fixture = ReleaseContractTests.run_fixture
    verify_candidate = ReleaseContractTests.verify_candidate

    def test_android_17_class_constants_are_rejected_in_the_candidate(self):
        for name in verify.ANDROID_17_ONLY_CLASSES:
            with self.subTest(name=name):
                self.responses[("dexdump", self.apk.name)] = f"|0002: const-class v0, L{name}; // type@044a\n"
                with self.assertRaisesRegex(verify.VerificationError, "Android 17-only"):
                    self.verify_candidate()

    def test_a_similar_class_name_is_allowed(self):
        self.responses[("dexdump", self.apk.name)] = "|0002: const-class v0, Landroid/window/TaskSnapshotFoo; // type@1\n"
        self.verify_candidate()

    def test_only_the_candidate_is_scanned_because_delivered_baselines_may_have_the_bug(self):
        self.verify_candidate()
        scanned = [Path(command[-1]).name for command in self.commands if Path(command[0]).name == "dexdump"]
        self.assertEqual([self.apk.name], scanned)

    def test_empty_dexdump_output_fails_closed(self):
        self.responses[("dexdump", self.apk.name)] = ""
        with self.assertRaisesRegex(verify.VerificationError, "no instructions"):
            self.verify_candidate()


class StableContractTests(unittest.TestCase):
    setUp = ReleaseContractTests.setUp
    run_fixture = ReleaseContractTests.run_fixture

    def stable(self, bootstrap=True, qa_changes=None, validation=False, source='a' * 40):
        selected = dict(channel='qa', packageName=verify.QA_PACKAGE, versionName='1.0.8', versionCode=9,
                        certificateSha256=CERT, debuggable=False, signatureVerified=True,
                        sourceRevision='a' * 40, sha256='d' * 64)
        selected.update(qa_changes or {})
        with patch.object(verify.subprocess, 'run', side_effect=self.run_fixture):
            return verify.verify_qa(self.apk, None if bootstrap else self.baseline, '1.0.8', 9, self.tools,
                                    channel='release', bootstrap_stable=bootstrap, qa_metadata=selected,
                                    source_revision=source, validation_only=validation)

    def configure_stable(self):
        self.responses[('aapt2', self.apk.name)] = badging(package=verify.RELEASE_PACKAGE)
        self.responses[('aapt2', self.baseline.name)] = badging(8, '1.0.7', package=verify.RELEASE_PACKAGE)

    def test_first_stable_owns_release_identity_and_explicit_no_baseline(self):
        self.configure_stable()
        result = self.stable()
        self.assertEqual(verify.RELEASE_PACKAGE, result['packageName'])
        self.assertEqual('release', result['channel'])
        self.assertEqual('first-stable-install', result['baselineMode'])
        self.assertTrue(result['stableBootstrap'])
        self.assertIsNone(result['baseline'])
        self.assertFalse(result['validationOnly'])
        self.assertEqual('d' * 64, result['selectedQa']['sha256'])
        self.assertTrue(all(Path(command[-1]) == self.apk for command in self.commands))

    def test_stable_upgrade_requires_previous_stable_package_and_progression(self):
        self.configure_stable()
        result = self.stable(bootstrap=False)
        self.assertFalse(result['stableBootstrap'])
        self.assertEqual('quiesced-upgrade', result['baselineMode'])
        self.assertTrue(result['baseline']['candidateIsNewer'])
        self.responses[('aapt2', self.baseline.name)] = badging(8, '1.0.7', package=verify.QA_PACKAGE + '.debug')
        with self.assertRaisesRegex(verify.VerificationError, 'package must be'):
            self.stable(bootstrap=False)
        self.responses[('aapt2', self.baseline.name)] = badging(package=verify.RELEASE_PACKAGE)
        with self.assertRaisesRegex(verify.VerificationError, 'strictly newer'):
            self.stable(bootstrap=False)

    def test_legacy_qa_apk_cannot_be_renamed_into_stable(self):
        self.responses[('aapt2', self.apk.name)] = badging(package=verify.QA_PACKAGE + '.debug')
        with self.assertRaisesRegex(verify.VerificationError, 'package must be'):
            self.stable()

    def test_selected_qa_version_source_and_certificate_are_required(self):
        self.configure_stable()
        for changes in ({'versionName': '1.0.9'}, {'versionCode': 10}, {'sourceRevision': 'b' * 40},
                        {'certificateSha256': 'e' * 64}, {'packageName': 'other.package'},
                        {'signatureVerified': False}, {'debuggable': True}, {'sha256': ''}):
            with self.subTest(changes=changes), self.assertRaises(verify.VerificationError):
                self.stable(qa_changes=changes)

    def test_private_validation_allows_only_source_difference_and_retains_marker(self):
        self.configure_stable()
        result = self.stable(source='b' * 40, validation=True)
        self.assertTrue(result['validationOnly'])
        self.assertEqual('b' * 40, result['sourceRevision'])
        self.assertEqual('a' * 40, result['selectedQa']['sourceRevision'])
        for changes in ({'versionCode': 10}, {'certificateSha256': 'e' * 64}, {'sourceRevision': 'not-a-sha'}):
            with self.subTest(changes=changes), self.assertRaises(verify.VerificationError):
                self.stable(qa_changes=changes, validation=True)

    def test_missing_or_contradictory_baseline_flags_fail_closed(self):
        for kwargs in ({}, {'channel': 'qa', 'bootstrap_stable': True}, {'channel': 'release'}):
            with self.subTest(kwargs=kwargs), self.assertRaises(verify.VerificationError):
                verify.verify_qa(self.apk, None, '1.0.8', 9, self.tools, **kwargs)
        with self.assertRaisesRegex(verify.VerificationError, 'must not claim'):
            verify.verify_qa(self.apk, self.baseline, '1.0.8', 9, self.tools, channel='release', bootstrap_stable=True)


def manifest(*permissions):
    services = "".join(
        f'      E: service (line=1)\n        A: android:permission="{name}" (Raw: "{name}")\n'
        for name in permissions)
    return ("N: android=http://schemas.android.com/apk/res/android\n  E: manifest (line=1)\n"
            "    E: application (line=2)\n" + services)


class CoreVariantTests(ReleaseContractTests.__base__):
    """XDA-021: a Core candidate must not declare what Play Protect blocks for browser installs."""

    setUp = ReleaseContractTests.setUp

    def run_fixture(self, command, **kwargs):
        if "xmltree" in command:
            self.commands.append(command)
            return subprocess.CompletedProcess(command, 0, self.manifest, "")
        return ReleaseContractTests.run_fixture(self, command, **kwargs)

    def verify_core(self, channel="qa"):
        with patch.object(verify.subprocess, "run", side_effect=self.run_fixture):
            return verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools, channel, variant="core")

    def test_core_candidate_without_flagged_services_records_the_variant(self):
        self.manifest = manifest("android.permission.BIND_JOB_SERVICE")
        metadata = self.verify_core()
        self.assertEqual("core", metadata["variant"])
        self.assertEqual([], metadata["coreManifest"]["forbiddenDeclarations"])
        self.assertEqual(["dump", "xmltree"], self.commands[-1][1:3])

    def test_core_candidate_with_any_flagged_declaration_is_rejected(self):
        for permission in verify.CORE_FORBIDDEN_PERMISSIONS:
            self.manifest = manifest(permission)
            with self.subTest(permission=permission), self.assertRaisesRegex(verify.VerificationError, "Play Protect"):
                self.verify_core()

    def test_core_requires_a_manifest_with_an_application(self):
        self.manifest = "N: android=http://schemas.android.com/apk/res/android\n"
        with self.assertRaisesRegex(verify.VerificationError, "application"):
            self.verify_core()

    def test_full_candidate_has_no_variant_marker_and_skips_the_manifest_check(self):
        self.manifest = manifest("android.permission.BIND_ACCESSIBILITY_SERVICE")
        with patch.object(verify.subprocess, "run", side_effect=self.run_fixture):
            metadata = verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)
        self.assertNotIn("variant", metadata)
        self.assertFalse(any("xmltree" in command for command in self.commands))

    def test_core_is_qa_only_and_variants_are_closed(self):
        self.manifest = manifest()
        with self.assertRaisesRegex(verify.VerificationError, "only to QA"):
            self.verify_core(channel="release")
        with self.assertRaisesRegex(verify.VerificationError, "Unknown build variant"):
            verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools, variant="lite")


DEV_CERT = verify.DEVELOPER_CERTIFICATE_SHA256


def rotated_signing(old_cert=CERT, new_cert=DEV_CERT):
    return (
        "Verifies\n"
        "Verified using v1 scheme (JAR signing): true\n"
        "Verified using v2 scheme (APK Signature Scheme v2): true\n"
        "Verified using v3 scheme (APK Signature Scheme v3): true\n"
        "Verified using v3.1 scheme (APK Signature Scheme v3.1): true\n"
        "Number of signers: 1\n"
        f"V3.1 Signer: (minSdkVersion=33, maxSdkVersion=2147483647) certificate SHA-256 digest: {new_cert}\n"
        f"V3.0 Signer: (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: {old_cert}\n"
    )


def rotated_lineage_output(old_cert=CERT, new_cert=DEV_CERT):
    return (
        f"Signer #1 in lineage certificate SHA-256 digest: {old_cert}\n"
        f"Signer #2 in lineage certificate SHA-256 digest: {new_cert}\n"
    )


class V3RotationTests(ReleaseContractTests.__base__):
    setUp = ReleaseContractTests.setUp

    def run_fixture(self, command, **kwargs):
        exe = Path(command[0]).name
        target = Path(command[-1]).name
        if exe == "apksigner" and command[1] == "lineage":
            self.commands.append(command)
            return subprocess.CompletedProcess(command, 0, self.lineage_responses[target], "")
        return ReleaseContractTests.run_fixture(self, command, **kwargs)

    def test_v3_rotated_candidate_upgrades_legacy_baseline(self):
        self.lineage_responses = {self.apk.name: rotated_lineage_output()}
        with patch.dict(self.responses, {("apksigner", self.apk.name): rotated_signing()}):
            with patch.object(verify.subprocess, "run", side_effect=self.run_fixture):
                metadata = verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)
        self.assertEqual(DEV_CERT, metadata["certificateSha256"])
        self.assertEqual([CERT, DEV_CERT], metadata["certificateLineage"])
        self.assertTrue(metadata["baseline"]["signerMatches"])

    def test_unrotated_developer_candidate_cannot_upgrade_legacy_baseline(self):
        with patch.dict(self.responses, {("apksigner", self.apk.name): signing(DEV_CERT)}):
            with patch.object(verify.subprocess, "run", side_effect=self.run_fixture):
                with self.assertRaisesRegex(verify.VerificationError, "Candidate signing certificate differs"):
                    verify.verify_qa(self.apk, self.baseline, "1.0.8", 9, self.tools)

    def test_v3_and_v2_mismatch_without_v31_rotation_is_rejected(self):
        ambiguous = signing() + f"V3.0 Signer: certificate SHA-256 digest: {DEV_CERT}\n"
        with self.assertRaisesRegex(verify.VerificationError, "unambiguous signing certificate"):
            verify.parse_signer(ambiguous)


if __name__ == "__main__":
    unittest.main()
