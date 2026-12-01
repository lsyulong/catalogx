import importlib.util
import json
import os
from pathlib import Path
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location("benchmark", Path(__file__).resolve().parents[1] / "benchmark.py")
benchmark = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(benchmark)


class BenchmarkTests(unittest.TestCase):
    def test_control_report_preserves_failed_request_distribution(self):
        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                body = json.dumps({"items": [], "total": 0}).encode()
                self.send_response(503 if "page=2" in self.path else 200)
                self.end_headers()
                self.wfile.write(body)
            def log_message(self, *args):
                pass
        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            args = SimpleNamespace(url=f"http://127.0.0.1:{server.server_port}", requests=8, concurrency=2, pages=2)
            with patch.dict(os.environ, CATALOGX_BENCH_TOKEN="synthetic-only", CATALOGX_BENCH_WORKSPACE="test-space"):
                report = benchmark.control(args)
            self.assertEqual({"200": 4, "503": 4}, report["statusCounts"])
            self.assertGreater(report["latencyMs"]["p95"], 0)
            self.assertNotIn("synthetic-only", json.dumps(report))
        finally:
            server.shutdown()
            server.server_close()
            thread.join(2)

    def test_dataset_generation_never_overwrites_existing_output(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "dataset.sql"
            args = SimpleNamespace(rows=1000000, output=str(target))
            self.assertFalse(benchmark.dataset(args)["executed"])
            self.assertIn("generate_series(1, 1000000)", target.read_text(encoding="utf-8"))
            with self.assertRaises(FileExistsError):
                benchmark.dataset(args)

    def test_credentials_are_not_forwarded_by_redirect_handler(self):
        self.assertIsNone(benchmark.NoRedirect().redirect_request(None, None, 302, "Found", {}, "https://other.invalid"))


if __name__ == "__main__":
    unittest.main()
