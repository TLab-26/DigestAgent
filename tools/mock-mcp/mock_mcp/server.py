"""HTTP-транспорт и жизненный цикл мок-MCP-сервера."""

from __future__ import annotations

import json
import sys
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import cast
from urllib.parse import urlsplit

from .config import Settings
from .data import Datasets
from .protocol import initialize_result, list_updates, tools_list_result


class MockMcpHandler(BaseHTTPRequestHandler):
    """Обрабатывает JSON-RPC 2.0 поверх HTTP без SSE и сессий."""

    protocol_version = "HTTP/1.1"

    @property
    def app(self) -> MockMcpServer:
        return cast(MockMcpServer, self.server)

    def version_string(self) -> str:
        return "MockMcp/" + self.app.settings.server_version

    def do_POST(self) -> None:
        source = self._source()
        if source is None:
            self._discard_body()
            self._send_not_found()
            return
        payload = self._read_payload()
        if payload is None:
            return
        if not self._is_valid_request(payload):
            self._send_rpc_error(None, -32600, "Invalid Request")
            return
        if "id" not in payload:
            self._send_empty(202)
            return
        request_id = payload["id"]
        method = payload["method"]
        if method == "initialize":
            self._send_result(
                request_id, initialize_result(source, self.app.settings)
            )
        elif method == "tools/list":
            self._send_result(request_id, tools_list_result(self.app.settings))
        elif method == "tools/call":
            self._handle_tool_call(source, request_id, payload.get("params"))
        elif method == "ping":
            self._send_result(request_id, {})
        else:
            self._send_rpc_error(request_id, -32601, f"Unknown method: {method}")

    def do_GET(self) -> None:
        if self._source() is None:
            self._send_not_found()
            return
        self.send_response(405)
        self.send_header("Allow", "POST")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, format: str, *args: object) -> None:
        sys.stderr.write("[mock-mcp] " + (format % args) + "\n")

    def _handle_tool_call(
        self, source: str, request_id: object, params: object
    ) -> None:
        if not isinstance(params, dict):
            self._send_rpc_error(request_id, -32602, "Invalid params")
            return
        if params.get("name") != self.app.settings.tool_name:
            self._send_rpc_error(
                request_id, -32602, f"Unknown tool: {params.get('name')}"
            )
            return
        self._send_result(
            request_id,
            list_updates(
                self.app.datasets[source],
                params.get("arguments"),
                datetime.now(timezone.utc),
                self.app.settings,
            ),
        )

    def _source(self) -> str | None:
        path = urlsplit(self.path).path
        prefix = "/mcp/"
        if not path.startswith(prefix):
            return None
        source = path[len(prefix) :].removesuffix("/")
        return source if source in self.app.datasets else None

    def _discard_body(self) -> None:
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if length > 0:
            self.rfile.read(length)

    def _read_payload(self) -> dict | None:
        try:
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(length) if length > 0 else b""
            payload = json.loads(body)
        except (ValueError, json.JSONDecodeError):
            self._send_rpc_error(None, -32700, "Parse error")
            return None
        if not isinstance(payload, dict):
            self._send_rpc_error(None, -32600, "Invalid Request")
            return None
        return payload

    @staticmethod
    def _is_valid_request(payload: dict) -> bool:
        if payload.get("jsonrpc") != "2.0":
            return False
        if not isinstance(payload.get("method"), str):
            return False
        if "id" in payload:
            request_id = payload["id"]
            if isinstance(request_id, bool) or not isinstance(request_id, (str, int)):
                return False
        return True

    def _send_result(self, request_id: object, result: dict) -> None:
        self._send_json({"jsonrpc": "2.0", "id": request_id, "result": result})

    def _send_rpc_error(self, request_id: object, code: int, message: str) -> None:
        self._send_json(
            {
                "jsonrpc": "2.0",
                "id": request_id,
                "error": {"code": code, "message": message},
            }
        )

    def _send_json(self, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _send_empty(self, status: int) -> None:
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _send_not_found(self) -> None:
        body = b'{"error":"Unknown MCP endpoint"}'
        self.send_response(404)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class MockMcpServer(ThreadingHTTPServer):
    """Многопоточный HTTP-сервер с общими настройками и наборами."""

    daemon_threads = True
    request_queue_size = 128

    def __init__(
        self,
        address: tuple[str, int],
        datasets: Datasets,
        settings: Settings,
    ) -> None:
        super().__init__(address, MockMcpHandler)
        self.datasets = datasets
        self.settings = settings

    def handle_error(self, request: object, client_address: object) -> None:
        if isinstance(sys.exc_info()[1], (ConnectionResetError, BrokenPipeError)):
            return
        super().handle_error(request, client_address)
