#!/usr/bin/env python3
"""Fails unless a built APK keeps the promises in PRIVACY.md.

Usage: scripts/check-privacy.py path/to.apk

Every check compares with an exact expectation. Something new, missing or unreadable fails until
somebody has thought about it and changed this file.
"""
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUILD_TOOLS = "35.0.0"
NDK = "28.2.13676358"
PACKAGE = "au.com.tablescribe.app"

PERMISSIONS = {f"android.permission.{name}" for name in (
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PROCESSING", "FOREGROUND_SERVICE_MICROPHONE",
    "RECORD_AUDIO", "WAKE_LOCK", "POST_NOTIFICATIONS")}
EXPORTED = {f"{PACKAGE}.MainActivity"}
LIBRARIES = {f"lib/arm64-v8a/{name}.so" for name in ("libtablescribe", "libsherpa-onnx-c-api", "libonnxruntime")}
OTHER_FILES = {"AndroidManifest.xml", "resources.arsc"}
# r8 is the compiler: it adds small helper classes of its own.
CLASSES = (PACKAGE.replace(".", "/") + "/", "com/android/tools/r8/")

DOMAINS = {"root", "file", "database", "sharedpref", "external"}
DEVICE_DOMAINS = {f"device_{name}" for name in DOMAINS - {"external"}}

NETWORK_CLASSES = re.compile(
    rb"L(?:java/net|javax/net|android/net|android/webkit|org/apache/http|android/bluetooth|dalvik/system)/[\w/$]+;")
HARMLESS_CLASSES = {b"Landroid/net/Uri;"}  # An address of a file, for instance.
SHARING = (b"android.intent.action.SEND", b"android.intent.action.VIEW")
SOCKETS = {"socket", "socketpair", "connect", "bind", "listen", "accept", "accept4", "send", "sendto", "sendmsg",
           "recv", "recvfrom", "recvmsg", "getaddrinfo", "gethostbyname"}

# Recordings, voice data, models, binaries and keys do not belong in a public repository.
PRIVATE_FILES = re.compile(
    r"\.(wav|pcm|m4a|mp3|aac|ogg|opus|flac|sealed|tzf|onnx|gz|bz2|zip|so|a|apk|aab|jks|keystore|p12|pem|key)$", re.I)

problems: list[str] = []


def expect(what: str, found: object, expected: object) -> None:
    ok = found == expected
    print(("ok    " if ok else "FAIL  ") + what)
    if not ok:
        problems.append(what)
        print(f"      expected {expected}\n      found    {found}")


def run(*command: str | Path) -> str:
    return subprocess.run([str(part) for part in command], check=True, capture_output=True, text=True).stdout


def elements(tree: str) -> list[tuple[int, str, dict[str, str]]]:
    """The elements of an `aapt2 dump xmltree`: depth, name and attributes."""
    found: list[tuple[int, str, dict[str, str]]] = []
    for line in tree.splitlines():
        if element := re.match(r"( *)E: ([\w-]+)", line):
            found.append((len(element[1]), element[2], {}))
        elif attribute := re.match(r" *A: (?:\S+:)?([\w-]+)(?:\(0x\w+\))?=\"?([^\" ]*)", line):
            found[-1][2][attribute[1]] = attribute[2]
    return found


def excluded(tree: str, section: str) -> set[str]:
    """The domains that a section of backup rules leaves out as a whole. Any include empties it."""
    domains: set[str] = set()
    inside = False
    for _, name, attributes in elements(tree):
        if name in ("cloud-backup", "device-transfer", "full-backup-content"):
            inside = name == section
        elif inside and name == "exclude" and attributes.get("path") == ".":
            domains.add(attributes["domain"])
        elif inside:
            return set()
    return domains


def check_manifest(aapt: Path, apk: Path) -> None:
    manifest = elements(run(aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", apk))
    asked = {attributes.get("name", "?") for _, name, attributes in manifest if name.startswith("uses-permission")}
    expect("asks for the expected permissions only, not for the internet", asked, PERMISSIONS)

    components = [(name, attributes) for _, name, attributes in manifest
                  if name in ("activity", "activity-alias", "service", "receiver", "provider")]
    # Without the attribute, Android may export a component that has an intent filter.
    exported = {attributes.get("name", "?") for _, attributes in components if attributes.get("exported") != "false"}
    expect("other apps can open the home screen only", exported, EXPORTED)

    application = next(attributes for _, name, attributes in manifest if name == "application")
    expect("backup is off", application.get("allowBackup"), "false")
    expect("backup rules are set", {"fullBackupContent", "dataExtractionRules"} <= application.keys(), True)
    old_rules = run(aapt, "dump", "xmltree", "--file", "res/xml/no_backup.xml", apk)
    rules = run(aapt, "dump", "xmltree", "--file", "res/xml/no_transfer.xml", apk)
    expect("nothing is backed up up to Android 11", excluded(old_rules, "full-backup-content") >= DOMAINS, True)
    expect("nothing is backed up to the cloud", excluded(rules, "cloud-backup"), DOMAINS | DEVICE_DOMAINS)
    expect("nothing is transferred to another device", excluded(rules, "device-transfer"), DOMAINS | DEVICE_DOMAINS)


def check_code(dexdump: Path, readelf: Path, apk: Path) -> None:
    descriptors = re.findall(r"Class descriptor\s*: 'L([^;]+);'", run(dexdump, "-l", "plain", apk))
    expect("has classes", bool(descriptors), True)
    expect("contains no third-party Java code", {name for name in descriptors if not name.startswith(CLASSES)}, set())

    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as folder:
        names = [name for name in archive.namelist() if not name.endswith("/")]
        dex = b"".join(archive.read(name) for name in names if name.endswith(".dex"))
        expect("Java code uses no network classes", set(NETWORK_CLASSES.findall(dex)) - HARMLESS_CLASSES, set())
        expect("Java code hands nothing to other apps", {text for text in SHARING if text in dex}, set())

        libraries = {name for name in names if name.endswith(".so")}
        expect("contains the expected native libraries", libraries, LIBRARIES)
        for name in sorted(libraries):
            symbols = run(readelf, "--dyn-syms", "--wide", archive.extract(name, folder))
            imported = {match[1] for match in re.finditer(r" UND +(\w+)", symbols)}
            expect(f"{Path(name).name} imports functions, but none for sockets",
                   (bool(imported), imported & SOCKETS), (True, set()))

        unexpected = {name for name in names if name not in libraries | OTHER_FILES
                      and not re.fullmatch(r"classes\d*\.dex|res/.+\.(xml|png|webp)|META-INF/.+", name)}
        expect("contains no other files, such as audio or models", unexpected, set())


def check_repository() -> None:
    tracked = run("git", "-C", ROOT, "ls-files").splitlines()
    expect("repository has files", bool(tracked), True)
    expect("repository holds no recordings, models, binaries or keys",
           [name for name in tracked if PRIVATE_FILES.search(name)], [])


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    apk = Path(sys.argv[1])
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools" / BUILD_TOOLS
    host = "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"
    check_manifest(tools / "aapt2", apk)
    check_code(tools / "dexdump", sdk / "ndk" / NDK / "toolchains/llvm/prebuilt" / host / "bin/llvm-readelf", apk)
    check_repository()
    if problems:
        sys.exit(f"{len(problems)} privacy checks failed")
    print("All privacy checks passed")


if __name__ == "__main__":
    main()
