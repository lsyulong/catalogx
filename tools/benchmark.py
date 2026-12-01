"""Opt-in capacity measurements against an isolated CatalogX deployment."""
import argparse
import concurrent.futures
import datetime
import hashlib
import json
import math
import os
from pathlib import Path
import statistics
import time
import urllib.error
import urllib.parse
import urllib.request


class Failure(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request(args, path, method="GET", body=None):
    token = os.environ.get("CATALOGX_BENCH_TOKEN", "")
    workspace = os.environ.get("CATALOGX_BENCH_WORKSPACE", "")
    if not token or not workspace:
        raise Failure("Set benchmark token and isolated workspace environment variables")
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {"Authorization": "Bearer " + token, "X-Workspace-Id": workspace, "Content-Type": "application/json"}
    req = urllib.request.Request(args.url + "/api/v1" + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.build_opener(NoRedirect).open(req, timeout=30) as response:
            payload = response.read(2 * 1024 * 1024 + 1)
            if len(payload) > 2 * 1024 * 1024:
                raise Failure("Response exceeded the benchmark budget")
            return response.status, json.loads(payload)
    except urllib.error.HTTPError as error:
        return error.code, {}
    except (OSError, ValueError):
        return 0, {}


def percentile(values, fraction):
    return sorted(values)[max(0, math.ceil(len(values) * fraction) - 1)]


def control(args):
    if not 1 <= args.requests <= 100000 or not 1 <= args.concurrency <= 32 or args.pages < 1:
        raise Failure("Use 1..100000 requests, 1..32 workers and a positive page count")
    for _ in range(5):
        if request(args, "/assets?page=1&size=20")[0] != 200:
            raise Failure("Warmup failed; verify target and permissions")
    def one(index):
        start = time.perf_counter()
        status, _ = request(args, "/assets?page=" + str(index % args.pages + 1) + "&size=20")
        return status, (time.perf_counter() - start) * 1000
    start = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.concurrency) as executor:
        samples = list(executor.map(one, range(args.requests)))
    elapsed = time.perf_counter() - start
    counts = {}
    for status, _ in samples:
        counts[str(status)] = counts.get(str(status), 0) + 1
    times = [duration for _, duration in samples]
    return {"kind": "control-plane-http", "requests": len(samples), "concurrency": args.concurrency,
            "seconds": elapsed, "requestsPerSecond": len(samples) / elapsed,
            "latencyMs": {"mean": statistics.mean(times), "p50": percentile(times, .5), "p95": percentile(times, .95), "p99": percentile(times, .99)},
            "statusCounts": counts, "serverResources": "collect /operations/metrics and host/container telemetry separately"}


def seed(args):
    if not args.allow_mutations or not 1 <= args.count <= 100000:
        raise Failure("Seeding requires --allow-mutations and 1..100000 objects in an isolated workspace")
    prefix = "bench_" + os.urandom(6).hex()
    for i in range(args.count):
        status, _ = request(args, "/assets", "POST", {"name": f"Benchmark {i}", "qualifiedName": f"{prefix}.table_{i}", "kind": "TABLE", "description": "Isolated capacity benchmark"})
        if status != 201:
            raise Failure("Seed interrupted; previously committed objects remain in the isolated workspace")
    return {"kind": "seed", "objects": args.count, "prefix": prefix}


def engine(args):
    if not args.allow_execution or not 1 <= args.timeout <= 3600:
        raise Failure("Use --allow-execution against a dedicated engine with a bounded timeout")
    sql_path = Path(args.sql_file)
    if sql_path.stat().st_size > 40000:
        raise Failure("SQL file exceeds budget")
    statement = sql_path.read_text(encoding="utf-8")
    if not statement.strip() or len(statement) > 10000:
        raise Failure("SQL text exceeds budget")
    started = time.perf_counter()
    status, run = request(args, "/execution/runs", "POST", {"profileId": args.profile, "sql": statement, "mode": "EXPORT"})
    if status != 202:
        raise Failure("Engine submission rejected")
    run_id = run["id"]
    deadline = time.monotonic() + args.timeout
    while run.get("state") in ("QUEUED", "RUNNING") and time.monotonic() < deadline:
        time.sleep(.5)
        status, run = request(args, "/execution/runs/" + run_id)
        if status != 200:
            raise Failure("Engine task became unavailable")
    if run.get("state") in ("QUEUED", "RUNNING"):
        request(args, "/execution/runs/" + run_id, "DELETE")
        raise Failure("Timeout; cancellation requested. Confirm source-side termination separately")
    return {"kind": "engine-export", "state": run.get("state"), "seconds": time.perf_counter() - started,
            "rows": run.get("rowCount"), "bytes": run.get("byteCount"), "truncated": run.get("truncated"),
            "sha256": run.get("sha256"), "sqlFileSha256": hashlib.sha256(sql_path.read_bytes()).hexdigest(),
            "resultAvailable": run.get("resultAvailable"), "runId": run_id,
            "scope": "Includes admission, initialization, execution and result writing; not pure engine throughput"}


def dataset(args):
    if args.rows not in (10000, 1000000, 100000000):
        raise Failure("Choose 10000, 1000000 or 100000000 rows")
    script = f"""-- Isolated PostgreSQL benchmark schema; review size and execute manually.
CREATE SCHEMA catalogx_bench;
CREATE TABLE catalogx_bench.orders AS
SELECT i::bigint AS id, ('region_' || (i % 16))::text AS region,
       (i % 100000)::numeric(14,2) AS amount, date '2024-01-01' + (i % 730)::integer AS ordered_on
FROM generate_series(1, {args.rows}) AS t(i);
ANALYZE catalogx_bench.orders;
-- SELECT region, count(*), sum(amount) FROM catalogx_bench.orders GROUP BY region;
"""
    with Path(args.output).open("x", encoding="utf-8") as output:
        output.write(script)
    return {"kind": "dataset-script", "rows": args.rows, "executed": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="https://localhost")
    parser.add_argument("--report")
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("control"); p.add_argument("--requests", type=int, default=100); p.add_argument("--concurrency", type=int, default=4); p.add_argument("--pages", type=int, default=1)
    p = sub.add_parser("seed"); p.add_argument("--count", type=int, default=1000); p.add_argument("--allow-mutations", action="store_true")
    p = sub.add_parser("engine"); p.add_argument("--profile", required=True); p.add_argument("--sql-file", required=True); p.add_argument("--timeout", type=int, default=660); p.add_argument("--allow-execution", action="store_true")
    p = sub.add_parser("dataset"); p.add_argument("--rows", type=int, default=1000000); p.add_argument("--output", required=True)
    args = parser.parse_args()
    uri = urllib.parse.urlsplit(args.url)
    if uri.scheme not in ("http", "https") or not uri.hostname or uri.username or uri.query or uri.fragment or uri.path not in ("", "/"):
        raise Failure("Provide an HTTP(S) origin without credentials")
    if uri.scheme == "http" and uri.hostname not in ("localhost", "127.0.0.1", "::1"):
        raise Failure("Remote benchmarks require HTTPS")
    args.url = args.url.rstrip("/")
    report = {"control": control, "seed": seed, "engine": engine, "dataset": dataset}[args.command](args)
    report.update({"timestamp": datetime.datetime.now(datetime.timezone.utc).isoformat(), "candidate": "0.5.0-SNAPSHOT", "upstreamVersion": os.environ.get("CATALOGX_BENCH_UPSTREAM_VERSION", "operator-must-record")})
    text = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        with Path(args.report).open("x", encoding="utf-8") as output:
            output.write(text + "\n")
    print(text)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (Failure, OSError, KeyError) as error:
        print(json.dumps({"error": str(error) if isinstance(error, Failure) else "Benchmark failed; inspect the isolated target without exposing credentials"}))
        raise SystemExit(1)
