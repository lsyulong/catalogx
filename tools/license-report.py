"""Generate a dependency inventory from resolved Gradle and npm metadata; no license is inferred."""
import argparse
import json
import os
import xml.etree.ElementTree as ET
from pathlib import Path


def report(root: Path, gradle_home: Path) -> dict:
    dependencies = []
    java_report = root / "backend/catalogx-server/build/reports/runtime-dependencies.txt"
    for coordinate in java_report.read_text(encoding="utf-8").splitlines():
        group, artifact, version = coordinate.split(":")
        directory = gradle_home / "caches/modules-2/files-2.1" / group / artifact / version
        licenses = []
        for pom in directory.glob("*/*.pom"):
            document = ET.parse(pom)
            for item in document.findall(".//{*}licenses/{*}license"):
                name = item.findtext("{*}name") or "unspecified"
                url = item.findtext("{*}url") or ""
                licenses.append({"name": name, "url": url})
        dependencies.append({"ecosystem": "maven", "coordinate": coordinate, "licenses": licenses, "metadataOnly": True})
    lock = json.loads((root / "apps/web/package-lock.json").read_text(encoding="utf-8"))
    for location, package in lock["packages"].items():
        if not location:
            continue
        dependencies.append({"ecosystem": "npm", "coordinate": location.split("node_modules/")[-1] + "@" + package["version"], "license": package.get("license", "unspecified"), "scope": "build" if package.get("dev") else "runtime", "metadataOnly": True})
    return {"format": "catalogx-dependencies-v1", "catalogxLicense": "undecided", "note": "Inventory metadata is not a legal determination. Distributed dependency LICENSE/NOTICE files remain authoritative; review missing and inherited licenses before public distribution.", "dependencies": dependencies}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    parser.add_argument("--gradle-home", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")))
    parser.add_argument("--output", type=Path, required=True)
    arguments = parser.parse_args()
    arguments.output.parent.mkdir(parents=True, exist_ok=True)
    arguments.output.write_text(json.dumps(report(arguments.root.resolve(), arguments.gradle_home.resolve()), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
