"""Общая обвязка для тестов HTTP-сервера."""

from __future__ import annotations

import http.client
import json
import threading
import unittest
from typing import Any

from mock_mcp.config import Settings
from mock_mcp.data import Datasets, load_datasets
from mock_mcp.server import MockMcpServer


class ServerTestCase(unittest.TestCase):
    settings: Settings
    datasets: Datasets
    server: MockMcpServer
    port: int
    thread: threading.Thread

    @classmethod
    def setUpClass(cls) -> None:
        cls.settings = Settings.from_env({})
        cls.datasets = load_datasets(cls.settings)
        cls.server = MockMcpServer(
            (cls.settings.host, 0), cls.datasets, cls.settings
        )
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=5)

    def post(
        self, path: str, payload: object, port: int | None = None
    ) -> tuple[int, dict[str, str], bytes]:
        body = json.dumps(payload).encode("utf-8")
        target_port = self.port if port is None else port
        connection = http.client.HTTPConnection(
            self.settings.host, target_port, timeout=5
        )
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
        port: int | None = None,
    ) -> tuple[int, dict[str, str], dict[str, Any]]:
        payload = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            payload["params"] = params
        status, headers, body = self.post(path, payload, port)
        return status, headers, json.loads(body)
