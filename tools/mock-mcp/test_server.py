#!/usr/bin/env python3
"""Проверки локального мок-MCP-сервера."""

from __future__ import annotations

import contextlib
import http.client
import io
import json
import socket
import threading
import unittest
from datetime import datetime, timedelta, timezone

import server


class MockMcpServerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.datasets = server.load_datasets()
        cls.server = server.MockMcpServer((server.HOST, 0), cls.datasets)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=5)

    def post(self, path: str, payload: object) -> tuple[int, dict, bytes]:
        body = json.dumps(payload).encode("utf-8")
        connection = http.client.HTTPConnection(server.HOST, self.port, timeout=5)
        try:
            connection.request(
                "POST",
                path,
                body=body,
                headers={"Content-Type": "application/json"},
            )
            response = connection.getresponse()
            headers = {name.lower(): value for name, value in response.getheaders()}
            return response.status, headers, response.read()
        finally:
            connection.close()

    def rpc(
        self,
        path: str,
        method: str,
        params: object = None,
        request_id: object = 1,
    ) -> tuple[int, dict, dict]:
        payload = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            payload["params"] = params
        status, headers, body = self.post(path, payload)
        return status, headers, json.loads(body)

    def test_initialize_returns_protocol_and_capabilities(self) -> None:
        status, headers, response = self.rpc(
            "/mcp/news",
            "initialize",
            {
                "protocolVersion": "2025-06-18",
                "capabilities": {},
                "clientInfo": {"name": "test", "version": "1.0"},
            },
        )

        self.assertEqual(status, 200)
        self.assertEqual(
            headers["content-type"], "application/json; charset=utf-8"
        )
        self.assertNotIn("mcp-session-id", headers)
        result = response["result"]
        self.assertEqual(result["protocolVersion"], "2025-06-18")
        self.assertEqual(result["capabilities"]["tools"], {})
        self.assertEqual(result["serverInfo"]["name"], "mock-news")

    def test_tools_list_contains_list_updates(self) -> None:
        status, _, response = self.rpc("/mcp/jira", "tools/list")

        self.assertEqual(status, 200)
        tools = response["result"]["tools"]
        self.assertEqual([tool["name"] for tool in tools], ["list_updates"])

    def test_news_period_returns_expected_updates(self) -> None:
        now = datetime.now(timezone.utc)
        status, _, response = self.rpc(
            "/mcp/news",
            "tools/call",
            {
                "name": "list_updates",
                "arguments": {
                    "from": (now - timedelta(hours=13)).isoformat(),
                    "to": now.isoformat(),
                },
            },
        )

        self.assertEqual(status, 200)
        result = response["result"]
        self.assertNotIn("isError", result)
        self.assertNotIn("structuredContent", result)
        records = json.loads(result["content"][0]["text"])
        expected = [
            record for record in self.datasets["news"]
            if record["date"] in ("-6h", "-12h")
        ]
        self.assertEqual(
            [
                {key: value for key, value in record.items()
                 if key not in ("date", "updatedAt")}
                for record in records
            ],
            [
                {key: value for key, value in record.items()
                 if key not in ("date", "updatedAt")}
                for record in expected
            ],
        )
        for record in records:
            for field in ("date", "updatedAt"):
                moment = datetime.fromisoformat(record[field])
                self.assertIsNotNone(moment.tzinfo)

    def test_empty_period_returns_empty_array_without_error(self) -> None:
        now = datetime.now(timezone.utc)
        status, _, response = self.rpc(
            "/mcp/news",
            "tools/call",
            {
                "name": "list_updates",
                "arguments": {
                    "from": (now - timedelta(hours=48)).isoformat(),
                    "to": (now - timedelta(hours=24)).isoformat(),
                },
            },
        )

        self.assertEqual(status, 200)
        result = response["result"]
        self.assertNotIn("isError", result)
        self.assertEqual(json.loads(result["content"][0]["text"]), [])

    def test_mail_keeps_its_own_fields(self) -> None:
        now = datetime.now(timezone.utc)
        _, _, response = self.rpc(
            "/mcp/mail",
            "tools/call",
            {
                "name": "list_updates",
                "arguments": {
                    "from": (now - timedelta(hours=27)).isoformat(),
                    "to": now.isoformat(),
                },
            },
        )

        records = json.loads(response["result"]["content"][0]["text"])
        self.assertGreater(len(records), 0)
        expected = {
            key: value for key, value in self.datasets["mail"][0].items()
            if key not in ("date", "updatedAt")
        }
        actual = {
            key: value for key, value in records[0].items()
            if key not in ("date", "updatedAt")
        }
        self.assertEqual(actual, expected)
        for record in records:
            self.assertIn("subject", record)
            self.assertIn("from", record)
            self.assertIn("to", record)
            self.assertNotIn("title", record)

    def test_period_with_reversed_bounds_returns_error(self) -> None:
        now = datetime.now(timezone.utc)
        _, _, response = self.rpc(
            "/mcp/news",
            "tools/call",
            {
                "name": "list_updates",
                "arguments": {
                    "from": now.isoformat(),
                    "to": (now - timedelta(hours=1)).isoformat(),
                },
            },
        )

        result = response["result"]
        self.assertTrue(result["isError"])
        self.assertIn("Неверный период", result["content"][0]["text"])

    def test_unknown_endpoint_is_404_and_jira_still_responds(self) -> None:
        status, _, _ = self.post(
            "/mcp/unknown",
            {"jsonrpc": "2.0", "id": 1, "method": "initialize"},
        )
        self.assertEqual(status, 404)

        status, _, response = self.rpc("/mcp/jira", "initialize")
        self.assertEqual(status, 200)
        self.assertEqual(response["result"]["protocolVersion"], "2025-06-18")

    def test_notification_returns_202_with_empty_body(self) -> None:
        status, _, body = self.post(
            "/mcp/news",
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
        )

        self.assertEqual(status, 202)
        self.assertEqual(body, b"")

    def test_request_id_is_echoed_by_value_and_type(self) -> None:
        for request_id in ("abc-1", 42):
            status, _, response = self.rpc(
                "/mcp/news", "tools/list", request_id=request_id
            )
            self.assertEqual(status, 200)
            self.assertEqual(response["id"], request_id)
            self.assertIs(type(response["id"]), type(request_id))

    def test_period_boundaries_are_inclusive(self) -> None:
        now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        updates = [{"title": "entry", "date": "-2h", "updatedAt": "-2h"}]
        start = now - timedelta(hours=2)

        selected = server.select_updates(updates, start, start, now)

        self.assertEqual(len(selected), 1)

    def test_dates_are_recalculated_for_each_request(self) -> None:
        record = {"date": "-2h", "updatedAt": "-2h"}
        first = server.render_record(
            record, datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        )
        second = server.render_record(
            record, datetime(2026, 1, 1, 13, tzinfo=timezone.utc)
        )

        self.assertEqual(first["date"], "2026-01-01T10:00:00+00:00")
        self.assertEqual(second["date"], "2026-01-01T11:00:00+00:00")

    def test_parallel_requests_are_served(self) -> None:
        errors: list[Exception] = []

        def worker() -> None:
            try:
                for _ in range(5):
                    status, _, response = self.rpc("/mcp/news", "ping")
                    if status != 200 or "result" not in response:
                        errors.append(
                            AssertionError(f"unexpected response: {status} {response}")
                        )
            except Exception as error:
                errors.append(error)

        threads = [threading.Thread(target=worker) for _ in range(20)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()

        self.assertEqual(errors, [])

    def test_occupied_port_reports_clear_error(self) -> None:
        with socket.socket() as listener:
            listener.bind((server.HOST, 0))
            listener.listen()
            port = listener.getsockname()[1]
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr):
                code = server.main(["--port", str(port)])

        self.assertEqual(code, 1)
        self.assertIn("уже занят", stderr.getvalue())

    def test_endpoint_accepts_trailing_slash(self) -> None:
        status, _, response = self.rpc("/mcp/jira/", "initialize")

        self.assertEqual(status, 200)
        self.assertEqual(response["result"]["serverInfo"]["name"], "mock-jira")


if __name__ == "__main__":
    unittest.main()
