#!/usr/bin/env python3
"""Lists newer stable releases of everything this repo pins, each beside the file that pins it.

Nothing updates itself: an update is a change someone chooses, reads the notes of and tests. Runs on the
Python that comes with Xcode's tools, so it uses the standard library alone.
"""

import concurrent.futures
import json
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = "gradle/libs.versions.toml"
MAVEN = [
    "https://dl.google.com/dl/android/maven2",
    "https://repo1.maven.org/maven2",
    "https://plugins.gradle.org/m2",
]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def numbers(version):
    return tuple(int(part) for part in re.findall(r"\d+", version))


def newest(versions):
    """The highest version made of numbers alone, which leaves out every alpha, beta, rc and dev build."""
    stable = [version for version in versions if re.fullmatch(r"v?\d+(\.\d+)+", version)]
    return max(stable, key=numbers, default=None)


def fetch(url):
    """The body of a URL, asked again a little later while its server says too many are asking."""
    for wait in (2, 5, 15, None):
        try:
            with urllib.request.urlopen(url, timeout=30) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code != 429 or wait is None:
                raise
            time.sleep(wait)
    raise AssertionError("the last try returns or raises")


def maven(module):
    """The newest of every repository's: one can hold only a module's old releases, as Google's does KSP's."""
    group, artifact = module.split(":")
    versions = []
    for repository in MAVEN:
        try:
            data = fetch(f"{repository}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml")
        except urllib.error.HTTPError as error:
            if error.code in (403, 404):
                continue
            raise
        versions += [node.text for node in ElementTree.fromstring(data).iter("version")]
    return newest(versions)


def tags(repository):
    listed = subprocess.run(
        ["git", "ls-remote", "--tags", "--refs", f"https://github.com/{repository}"],
        capture_output=True, text=True, check=True, timeout=60,
    ).stdout
    return newest(line.rsplit("/", 1)[1] for line in listed.splitlines())


def catalog():
    """One row per version in the catalog, asked of the first module or plugin that uses it."""
    text = read(CATALOG)
    versions = dict(re.findall(r'^([\w-]+) = "([^"]+)"', text, re.M))
    asked = {}
    for module, name in re.findall(r'module = "([^"]+)", version\.ref = "([^"]+)"', text):
        asked.setdefault(name, module)
    for plugin, name in re.findall(r'id = "([^"]+)", version\.ref = "([^"]+)"', text):
        asked.setdefault(name, f"{plugin}:{plugin}.gradle.plugin")
    # ktlint's engine is named by its version alone, for the plugin to fetch.
    asked["ktlint-engine"] = "com.pinterest.ktlint:ktlint-cli"
    missing = versions.keys() - asked.keys()
    if missing:
        sys.exit(f"error: nothing in {CATALOG} uses {', '.join(sorted(missing))}, so it cannot be looked up")
    return [(CATALOG, name, versions[name], maven, module) for name, module in asked.items()]


def actions():
    pins = {}
    for path in sorted((ROOT / ".github").rglob("*.yml")):
        for name, version in re.findall(r"uses: ([\w.-]+/[\w.-]+)[^@\s]*@\w+ # v([\d.]+)", path.read_text("utf-8")):
            pins[name] = (str(path.relative_to(ROOT)), name, version, tags, name)
    return list(pins.values())


def tools():
    script = read("scripts/tools.sh")
    repositories = {
        "XCODEGEN": "yonaskolb/XcodeGen",
        "SWIFTLINT": "realm/SwiftLint",
        "ACTIONLINT": "rhysd/actionlint",
        "SHELLCHECK": "koalaman/shellcheck",
    }
    pinned = re.findall(r"^([A-Z]+)=([\d.]+)$", script, re.M)
    return [("scripts/tools.sh", name.lower(), version, tags, repositories[name]) for name, version in pinned]


def others():
    gradle = re.search(r"gradle-([\d.]+)-bin", read("gradle/wrapper/gradle-wrapper.properties"))[1]
    grdb = re.search(r"exactVersion: ([\d.]+)", read("ios/project.yml"))[1]
    current = "https://services.gradle.org/versions/current"
    return [
        ("gradle/wrapper", "gradle", gradle, lambda url: json.loads(fetch(url))["version"], current),
        ("ios/project.yml", "GRDB", grdb, tags, "groue/GRDB.swift"),
    ]


def main():
    pins = catalog() + actions() + tools() + others()
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        asked = [(pin, pool.submit(pin[3], pin[4])) for pin in pins]
    newer, unknown = [], []
    for (path, name, version, _, source), future in asked:
        try:
            latest = future.result()
        except (OSError, subprocess.SubprocessError, ElementTree.ParseError) as error:
            unknown.append(f"{name} ({source}): {error}")
            continue
        if latest is None:
            unknown.append(f"{name} ({source}): no stable release found")
        elif numbers(latest) > numbers(version):
            newer.append((path, name, version, latest.lstrip("v")))

    for path, name, version, latest in sorted(newer):
        print(f"{path:<34} {name:<32} {version:<12} -> {latest}")
    print(f"{len(newer)} of {len(pins)} pinned versions have a newer stable release.")
    if unknown:
        sys.exit("error: could not look up:\n  " + "\n  ".join(unknown))


if __name__ == "__main__":
    main()
