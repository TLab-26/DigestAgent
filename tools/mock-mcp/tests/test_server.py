#!/usr/bin/env python3
"""Проверки HTTP-контракта мок-MCP-сервера."""

from __future__ import annotations

import json
import threading
import unittest
from datetime import datetime, timedelta, timezone

from mock_mcp.config import Settings
from mock_mcp.data import load_datasets
from mock_mcp.server import MockMcpServer
from tests.support import ServerTestCase


class MockMcpServerTests(ServerTestCase):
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
            record
            for record in self.datasets["news"]
            if record["date"] in ("-6h", "-12h")
        ]
        self.assertEqual(
            [
                {
                    key: value
                    for key, value in record.items()
                    if key not in ("date", "updatedAt")
                }
                for record in records
            ],
            [
                {
                    key: value
                    for key, value in record.items()
                    if key not in ("date", "updatedAt")
                }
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
            key: value
            for key, value in self.datasets["mail"][0].items()
            if key not in ("date", "updatedAt")
        }
        actual = {
            key: value
            for key, value in records[0].items()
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

    def test_empty_object_is_invalid_request(self) -> None:
        status, _, body = self.post("/mcp/news", {})
        response = json.loads(body)

        self.assertEqual(status, 200)
        self.assertEqual(response["error"]["code"], -32600)
        self.assertIsNone(response["id"])

    def test_missing_jsonrpc_version_is_invalid_request(self) -> None:
        status, _, body = self.post(
            "/mcp/news", {"id": 1, "method": "initialize"}
        )
        response = json.loads(body)

        self.assertEqual(status, 200)
        self.assertEqual(response["error"]["code"], -32600)
        self.assertIsNone(response["id"])

    def test_wrong_jsonrpc_version_is_invalid_request(self) -> None:
        status, _, body = self.post(
            "/mcp/news",
            {"jsonrpc": "1.0", "id": 1, "method": "initialize"},
        )
        response = json.loads(body)

        self.assertEqual(status, 200)
        self.assertEqual(response["error"]["code"], -32600)
        self.assertIsNone(response["id"])

    def test_non_string_method_is_invalid_request(self) -> None:
        status, _, body = self.post(
            "/mcp/news", {"jsonrpc": "2.0", "id": 1, "method": 42}
        )
        response = json.loads(body)

        self.assertEqual(status, 200)
        self.assertEqual(response["error"]["code"], -32600)
        self.assertIsNone(response["id"])

    def test_invalid_request_id_types_are_rejected(self) -> None:
        for request_id in (True, 1.5, None, [], {}):
            with self.subTest(request_id=request_id):
                status, _, body = self.post(
                    "/mcp/news",
                    {
                        "jsonrpc": "2.0",
                        "id": request_id,
                        "method": "initialize",
                    },
                )
                response = json.loads(body)

                self.assertEqual(status, 200)
                self.assertEqual(response["error"]["code"], -32600)
                self.assertIsNone(response["id"])

    def test_request_id_is_echoed_by_value_and_type(self) -> None:
        for request_id in ("abc-1", 42):
            status, _, response = self.rpc(
                "/mcp/news", "tools/list", request_id=request_id
            )
            self.assertEqual(status, 200)
            self.assertEqual(response["id"], request_id)
            self.assertIs(type(response["id"]), type(request_id))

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

    def test_endpoint_accepts_trailing_slash(self) -> None:
        status, _, response = self.rpc("/mcp/jira/", "initialize")

        self.assertEqual(status, 200)
        self.assertEqual(response["result"]["serverInfo"]["name"], "mock-jira")

    def test_custom_settings_are_used_by_server(self) -> None:
        settings = Settings.from_env(
            {
                "MOCK_MCP_SOURCES": "news",
                "MOCK_MCP_PROTOCOL_VERSION": "2025-03-26",
                "MOCK_MCP_SERVER_VERSION": "9.9.9",
                "MOCK_MCP_TOOL_NAME": "fetch_news",
            }
        )
        temporary = MockMcpServer(
            (settings.host, 0), load_datasets(settings), settings
        )
        port = temporary.server_address[1]
        thread = threading.Thread(target=temporary.serve_forever, daemon=True)
        thread.start()
        try:
            _, headers, response = self.rpc("/mcp/news", "initialize", port=port)
            self.assertEqual(headers["server"], "MockMcp/9.9.9")
            self.assertEqual(response["result"]["protocolVersion"], "2025-03-26")
            self.assertEqual(response["result"]["serverInfo"]["version"], "9.9.9")

            _, _, response = self.rpc("/mcp/news", "tools/list", port=port)
            tools = response["result"]["tools"]
            self.assertEqual([tool["name"] for tool in tools], ["fetch_news"])

            now = datetime.now(timezone.utc)
            arguments = {
                "from": (now - timedelta(hours=13)).isoformat(),
                "to": now.isoformat(),
            }
            _, _, response = self.rpc(
                "/mcp/news",
                "tools/call",
                {"name": "fetch_news", "arguments": arguments},
                port=port,
            )
            self.assertNotIn("isError", response["result"])

            _, _, response = self.rpc(
                "/mcp/news",
                "tools/call",
                {"name": "list_updates", "arguments": arguments},
                port=port,
            )
            self.assertEqual(response["error"]["code"], -32602)
        finally:
            temporary.shutdown()
            temporary.server_close()
            thread.join(timeout=5)


if __name__ == "__main__":
    unittest.main()
