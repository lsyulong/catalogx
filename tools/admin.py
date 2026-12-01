"""CatalogX backup, integrity verification and restore into new/empty PostgreSQL databases.

No shell interpolation, password arguments, environment dumps, cleaning or database deletion.
Gravitino PostgreSQL and offline file metadata are separate opt-in backup sources.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath
from urllib.parse import parse_qs, urlparse


class OperationError(RuntimeError):
    pass


def command(arguments: list[str], environment: dict[str, str], *, capture: bool = False) -> str:
    try:
        completed = subprocess.run(
            arguments,
            env=environment,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            timeout=1800,
            check=False,
            creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        raise OperationError(f"{Path(arguments[0]).name} could not complete") from error
    if completed.returncode:
        # Database error output may contain connection details or data. Keep it out of CLI logs.
        raise OperationError(f"{Path(arguments[0]).name} failed (exit {completed.returncode})")
    return completed.stdout.decode("utf-8", errors="replace") if capture else ""


def database(prefix: str) -> tuple[str, dict[str, str]]:
    raw = os.environ.get(prefix + "DATABASE_URL", "")
    parsed = urlparse(raw.removeprefix("jdbc:"))
    if parsed.scheme != "postgresql" or not parsed.hostname or parsed.username or parsed.password:
        raise OperationError(f"Configure {prefix}DATABASE_URL as a PostgreSQL URL without credentials")
    db = parsed.path.removeprefix("/")
    if not re.fullmatch(r"[a-zA-Z_][a-zA-Z0-9_-]{0,62}", db):
        raise OperationError("Unsupported database identifier")
    environment = os.environ.copy()
    environment.update(
        PGHOST=parsed.hostname,
        PGPORT=str(parsed.port or 5432),
        PGDATABASE=db,
        PGUSER=os.environ.get(prefix + "DATABASE_USERNAME", ""),
        PGPASSWORD=os.environ.get(prefix + "DATABASE_PASSWORD", ""),
    )
    mode = parse_qs(parsed.query).get("sslmode", [os.environ.get("PGSSLMODE", "prefer")])[0]
    if mode not in {"disable", "allow", "prefer", "require", "verify-ca", "verify-full"}:
        raise OperationError("Invalid PostgreSQL TLS mode")
    environment["PGSSLMODE"] = mode
    if not environment["PGUSER"] or not environment["PGPASSWORD"]:
        raise OperationError(f"Configure {prefix}DATABASE_USERNAME and {prefix}DATABASE_PASSWORD")
    return db, environment


def protect(path: Path, directory: bool = False) -> None:
    if os.name == "nt":
        raw = subprocess.check_output(["whoami", "/user", "/fo", "csv", "/nh"], creationflags=subprocess.CREATE_NO_WINDOW)
        match = re.search(rb"S-1-[0-9-]+", raw)
        if not match:
            raise OperationError("Cannot determine the owner SID for protected backup storage")
        identity = "*" + match.group().decode("ascii")
        permissions = ":(OI)(CI)(F)" if directory else ":(F)"
        command(["icacls", str(path), "/inheritance:r", "/grant:r", identity + permissions], os.environ.copy())
    else:
        path.chmod(0o700 if directory else 0o600)


def digest(path: Path) -> tuple[int, str]:
    sha = hashlib.sha256()
    size = 0
    with path.open("rb") as source:
        while data := source.read(1024 * 1024):
            sha.update(data)
            size += len(data)
    return size, sha.hexdigest()


def valid_member(name: str) -> bool:
    member = PurePosixPath(name)
    return not member.is_absolute() and ".." not in member.parts and "\\" not in name and ":" not in name


def verify_open(archive: zipfile.ZipFile) -> dict:
    names = archive.namelist()
    if len(names) > 100_000 or len(names) != len(set(names)) or "manifest.json" not in names:
        raise OperationError("Invalid archive member list")
    for info in archive.infolist():
        mode = info.external_attr >> 16
        if not valid_member(info.filename) or stat.S_ISLNK(mode) or info.is_dir():
            raise OperationError("Archive contains an unsafe entry")
    if archive.getinfo("manifest.json").file_size > 4 * 1024 * 1024:
        raise OperationError("Backup manifest is too large")
    manifest = json.loads(archive.read("manifest.json"))
    if not isinstance(manifest, dict):
        raise OperationError("Invalid backup manifest")
    if manifest.get("format") != "catalogx-backup-v1" or not isinstance(manifest.get("files"), dict):
        raise OperationError("Unsupported backup format")
    if set(names) != set(manifest["files"]) | {"manifest.json"} or "platform.dump" not in manifest["files"]:
        raise OperationError("Manifest and archive disagree")
    total = 0
    for name, expected in manifest["files"].items():
        if not isinstance(expected, dict) or not isinstance(expected.get("bytes"), int) or expected["bytes"] < 0:
            raise OperationError("Invalid manifest size")
        total += expected["bytes"]
        if total > 100 * 1024**3 or archive.getinfo(name).file_size != expected["bytes"]:
            raise OperationError("Archive size does not match the manifest or exceeds the 100 GiB budget")
        actual = hashlib.sha256()
        count = 0
        with archive.open(name) as source:
            while data := source.read(1024 * 1024):
                count += len(data)
                if count > expected["bytes"]:
                    raise OperationError("Archive entry exceeds declared size")
                actual.update(data)
        if count != expected["bytes"] or actual.hexdigest() != expected.get("sha256"):
            raise OperationError("Backup integrity check failed")
    return manifest


def add_file(archive: zipfile.ZipFile, files: dict, source: Path, name: str) -> None:
    if source.is_symlink() or not source.is_file() or not valid_member(name):
        raise OperationError("Backup inputs must be regular files")
    size, sha = digest(source)
    files[name] = {"bytes": size, "sha256": sha}
    archive.write(source, name)


def backup(arguments: argparse.Namespace) -> dict:
    output = arguments.archive.resolve()
    if output.exists():
        raise OperationError("Refusing to overwrite an existing backup")
    output.parent.mkdir(parents=True, exist_ok=True)
    partial = output.with_name(output.name + ".part")
    if partial.exists():
        raise OperationError("A partial backup already exists; inspect it before retrying")
    _, environment = database("CATALOGX_")
    files: dict = {}
    try:
        with tempfile.TemporaryDirectory(prefix="catalogx-backup-") as temporary:
            directory = Path(temporary).resolve()
            protect(directory, True)
            dump = directory / "platform.dump"
            command([arguments.pg_dump, "--format=custom", "--no-owner", "--no-privileges", "--file", str(dump)], environment)
            partial.touch(mode=0o600, exist_ok=False)
            protect(partial)
            with zipfile.ZipFile(partial, "w", compression=zipfile.ZIP_DEFLATED, allowZip64=True) as archive:
                add_file(archive, files, dump, "platform.dump")
                if arguments.include_gravitino:
                    _, gravitino_environment = database("CATALOGX_GRAVITINO_")
                    external = directory / "gravitino.dump"
                    command([arguments.pg_dump, "--format=custom", "--no-owner", "--no-privileges", "--file", str(external)], gravitino_environment)
                    add_file(archive, files, external, "gravitino.dump")
                if arguments.gravitino_data:
                    if not arguments.gravitino_offline:
                        raise OperationError("File-based Gravitino metadata requires --gravitino-offline")
                    root = arguments.gravitino_data.resolve(strict=True)
                    for source in root.rglob("*"):
                        if source.is_symlink():
                            raise OperationError("Gravitino metadata must not contain symlinks")
                        if source.is_file():
                            add_file(archive, files, source, "gravitino-data/" + source.relative_to(root).as_posix())
                for index, configuration in enumerate(arguments.execution_config):
                    if configuration.name.startswith(".env") or configuration.suffix.lower() == ".env":
                        raise OperationError("Keep credential environment files outside the backup bundle")
                    add_file(archive, files, configuration.resolve(strict=True), f"execution-config/{index}-{configuration.name}")
                manifest = {"format": "catalogx-backup-v1", "createdAt": datetime.now(timezone.utc).isoformat(), "files": files, "masterKeyAutomaticallyCollected": False, "businessDataIncluded": False}
                archive.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2))
            with zipfile.ZipFile(partial) as archive:
                verify_open(archive)
            with partial.open("rb+") as complete:
                os.fsync(complete.fileno())
            os.link(partial, output)  # Atomic publication without replacing an existing destination.
            partial.unlink()
            return {"verified": True, "files": len(files), "bytes": output.stat().st_size, "sha256": digest(output)[1]}
    except BaseException:
        if partial.exists():
            partial.unlink()  # Only this tool's explicitly named newly created partial file.
        raise


def extract(archive: zipfile.ZipFile, name: str, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    with archive.open(name) as source, target.open("xb") as output:
        shutil.copyfileobj(source, output, length=1024 * 1024)


def restore_database(dump: Path, prefix: str, target: str, arguments: argparse.Namespace) -> None:
    source, environment = database(prefix)
    if not re.fullmatch(r"[a-z][a-z0-9_]{0,62}", target) or target == source:
        raise OperationError("Restore requires a distinct new/empty database name")
    user = os.environ.get(prefix + "RESTORE_USERNAME")
    if user:
        environment["PGUSER"] = user
        environment["PGPASSWORD"] = os.environ.get(prefix + "RESTORE_PASSWORD", "")
    command([arguments.pg_restore, "--list", str(dump)], environment)
    if arguments.create_database:
        command([arguments.createdb, "--maintenance-db=postgres", target], environment)
    environment["PGDATABASE"] = target
    count = command([arguments.psql, "--no-psqlrc", "--tuples-only", "--no-align", "--set=ON_ERROR_STOP=1", "--command", "SELECT count(*) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema')"], environment, capture=True).strip()
    if count != "0":
        raise OperationError("Restore target is not empty; no cleaning or overwrite is performed")
    command([arguments.pg_restore, "--exit-on-error", "--single-transaction", "--no-owner", "--no-privileges", "--dbname", target, str(dump)], environment)


def restore(arguments: argparse.Namespace) -> dict:
    with zipfile.ZipFile(arguments.archive.resolve(strict=True)) as archive:
        manifest = verify_open(archive)
        if not arguments.platform_only:
            if "gravitino.dump" in manifest["files"] and not arguments.gravitino_database:
                raise OperationError("Provide the Gravitino restore database or explicitly choose --platform-only")
            if any(name.startswith("gravitino-data/") for name in manifest["files"]) and not arguments.gravitino_target:
                raise OperationError("Provide an empty Gravitino file target or explicitly choose --platform-only")
        with tempfile.TemporaryDirectory(prefix="catalogx-restore-") as temporary:
            root = Path(temporary).resolve()
            protect(root, True)
            dump = root / "platform.dump"
            extract(archive, "platform.dump", dump)
            restore_database(dump, "CATALOGX_", arguments.database, arguments)
            restored = ["platform"]
            if not arguments.platform_only and "gravitino.dump" in manifest["files"] and arguments.gravitino_database:
                if arguments.gravitino_database == arguments.database:
                    raise OperationError("Gravitino and platform restore targets must differ")
                external = root / "gravitino.dump"
                extract(archive, "gravitino.dump", external)
                restore_database(external, "CATALOGX_GRAVITINO_", arguments.gravitino_database, arguments)
                restored.append("gravitino-postgresql")
            entries = [name for name in manifest["files"] if name.startswith("gravitino-data/")]
            if not arguments.platform_only and entries and arguments.gravitino_target:
                target = arguments.gravitino_target.resolve()
                if target.exists() and any(target.iterdir()):
                    raise OperationError("Gravitino file restore requires an empty target directory")
                target.mkdir(parents=True, exist_ok=True)
                protect(target, True)
                for name in entries:
                    destination = target.joinpath(*PurePosixPath(name).parts[1:])
                    if not destination.resolve().is_relative_to(target):
                        raise OperationError("Unsafe Gravitino restore path")
                    extract(archive, name, destination)
                restored.append("gravitino-files")
            return {"verified": True, "restored": restored, "executionConfiguration": "available in the archive; review before provisioning", "masterKey": "inject separately before starting CatalogX"}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    subcommands = parser.add_subparsers(dest="operation", required=True)
    create = subcommands.add_parser("backup")
    create.add_argument("archive", type=Path)
    create.add_argument("--pg-dump", default="pg_dump")
    create.add_argument("--include-gravitino", action="store_true")
    create.add_argument("--gravitino-data", type=Path)
    create.add_argument("--gravitino-offline", action="store_true")
    create.add_argument("--execution-config", type=Path, action="append", default=[])
    check = subcommands.add_parser("verify")
    check.add_argument("archive", type=Path)
    check.add_argument("--expected-sha256")
    recover = subcommands.add_parser("restore")
    recover.add_argument("archive", type=Path)
    recover.add_argument("--database", required=True)
    recover.add_argument("--create-database", action="store_true")
    recover.add_argument("--platform-only", action="store_true")
    recover.add_argument("--expected-sha256")
    recover.add_argument("--gravitino-database")
    recover.add_argument("--gravitino-target", type=Path)
    for executable in ["pg_restore", "createdb", "psql"]:
        recover.add_argument("--" + executable.replace("_", "-"), default=executable)
    arguments = parser.parse_args()
    try:
        expected = getattr(arguments, "expected_sha256", None)
        if expected and (not re.fullmatch(r"[a-fA-F0-9]{64}", expected) or digest(arguments.archive.resolve(strict=True))[1] != expected.lower()):
            raise OperationError("Whole-archive checksum mismatch")
        if arguments.operation == "backup":
            result = backup(arguments)
        elif arguments.operation == "restore":
            result = restore(arguments)
        else:
            with zipfile.ZipFile(arguments.archive.resolve(strict=True)) as archive:
                result = {"verified": True, "files": len(verify_open(archive)["files"])}
        print(json.dumps(result, ensure_ascii=False))
        return 0
    except OperationError as error:
        print(str(error) + ". No database cleaning is performed.", file=sys.stderr)
        return 1
    except (OSError, ValueError, zipfile.BadZipFile, KeyError) as failure:
        # No traceback/arguments/connection values; binary restore may have completed earlier components.
        print(f"Operation did not complete [{type(failure).__name__}]. Check configuration, archive integrity and empty restore targets. No database cleaning is performed.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
