"""Looks up every library of this project in the public vulnerability database osv.dev.

A known problem in a library that is part of the app fails the run. A problem in a tool that only runs while building
is listed, because those versions are chosen by the Android Gradle plugin. Only public library names are sent.

    gradlew -q :app:dependencies --configuration releaseRuntimeClasspath > deps.txt
    python scripts/check_libraries.py gradle/verification-metadata.xml deps.txt
"""
import json
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

NS = "{https://schema.gradle.org/dependency-verification}"
API = "https://api.osv.dev/v1/"
LINE = re.compile(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::([\w.\-]+))?(?: -> ([\w.\-]+))?")


def ask(path, body=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(API + path, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=60) as answer:
        return json.load(answer)


def read_text(path):
    # Windows PowerShell writes UTF-16.
    with open(path, "rb") as file:
        raw = file.read()
    return raw.decode("utf-16" if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig")


def vulnerabilities(libraries):
    """All known vulnerability ids for each library."""
    found = {}
    for start in range(0, len(libraries), 100):
        part = libraries[start:start + 100]
        queries = [{"package": {"ecosystem": "Maven", "name": f"{g}:{n}"}, "version": v} for g, n, v in part]
        results = ask("querybatch", {"queries": queries})["results"]
        if len(results) != len(part):
            sys.exit("osv.dev sent an incomplete answer")
        for library, result in zip(part, results):
            if result.get("vulns"):
                found[library] = [v["id"] for v in result["vulns"]]
    return found


def main(metadata, dependencies):
    everything = {(c.get("group"), c.get("name"), c.get("version")) for c in ET.parse(metadata).iter(NS + "component")}
    in_app = {(m[1], m[2], m[4] or m[3]) for m in LINE.finditer(read_text(dependencies)) if m[4] or m[3]}
    if len(in_app) < 20 or len(everything) < len(in_app):
        sys.exit("The library lists look incomplete, so nothing was checked")
    # An old version with a famous problem shows that the database really answers.
    if not vulnerabilities([("org.apache.logging.log4j", "log4j-core", "2.14.1")]):
        sys.exit("osv.dev does not find a well-known problem, so the result cannot be trusted")

    found = vulnerabilities(sorted(everything | in_app))
    failed = False
    for library, ids in sorted(found.items()):
        inside = library in in_app
        failed |= inside
        for vulnerability in ids:
            detail = ask(f"vulns/{vulnerability}")
            level = detail.get("database_specific", {}).get("severity", "unknown")
            print(f"{'IN THE APP' if inside else 'build tool'}  {':'.join(library)}  {vulnerability}  {level}  {detail.get('summary', '')}")
    print(f"{len(in_app)} libraries in the app, {len(everything | in_app)} in the whole project, {len(found)} with known problems")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main(*sys.argv[1:3])
