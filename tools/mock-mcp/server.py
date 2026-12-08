#!/usr/bin/env python3
"""Локальный мок-MCP-сервер для наборов docs/mock-data."""

from __future__ import annotations

import argparse
import errno
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

HOST = "127.0.0.1"
DEFAULT_PORT = 8091
PROTOCOL_VERSION = "2025-06-18"
SERVER_VERSION = "1.0.0"
SOURCES = ("news", "jira", "ci", "mail", "jobs", "english")
DATA_DIR = Path(__file__).resolve().parents[2] / "docs" / "mock-data"
TOOL_NAME = "list_updates"
SHIFT_PATTERN = re.compile(r"^-(\d+)([mhd])$")
SHIFT_UNITS = {"m": "minutes", "h": "hours", "d": "days"}


def parse_shift(value: str) -> timedelta:
    match = SHIFT_PATTERN.fullmatch(value.strip())
    if match is None:
        raise ValueError("ожидается относительная дата вида -2h, -30m или -1d")
    amount = int(match.group(1))
    return -timedelta(**{SHIFT_UNITS[match.group(2)]: amount})


def load_datasets(data_dir: Path = DATA_DIR) -> dict[str, list[dict]]:
    datasets: dict[str, list[dict]] = {}
    for source in SOURCES:
        path = data_dir / f"{source}.json"
        try:
            payload = json.loads(path.read_text(encoding="utf-8"))
        except OSError as error:
            raise ValueError(f"не удалось прочитать набор {path}: {error}") from error
        except json.JSONDecodeError as error:
            raise ValueError(f"набор {path} содержит некорректный JSON: {error}") from error
        updates = payload.get("updates") if isinstance(payload, dict) else None
        if not isinstance(updates, list):
            raise ValueError(f"в наборе {path} нет массива updates")
        for index, record in enumerate(updates, start=1):
            if not isinstance(record, dict):
                raise ValueError(f"запись {index} набора {path} должна быть объектом")
            for field in ("date", "updatedAt"):
                value = record.get(field)
                if not isinstance(value, str):
                    raise ValueError(f"в записи {index} набора {path} нет поля {field}")
                try:
                    parse_shift(value)
                except ValueError as error:
                    raise ValueError(
                        f"в записи {index} набора {path} поле {field}: {error}"
                    ) from error
        datasets[source] = updates
    return datasets


def format_instant(value: datetime) -> str:
    return value.astimezone(timezone.utc).replace(microsecond=0).isoformat()


def render_record(record: dict, now: datetime) -> dict:
    rendered = dict(record)
    for field in ("date", "updatedAt"):
        rendered[field] = format_instant(now + parse_shift(record[field]))
    return rendered


def select_updates(
    updates: list[dict], start: datetime, end: datetime, now: datetime
) -> list[dict]:
    selected = []
    for record in updates:
        moment = now + parse_shift(record["date"])
        if start <= moment <= end:
            selected.append(render_record(record, now))
    return selected


def parse_instant(value: object, field: str) -> datetime:
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{field} должен быть датой в ISO-8601")
    text = value.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        moment = datetime.fromisoformat(text)
    except ValueError as error:
        raise ValueError(f"{field} должен быть датой в ISO-8601") from error
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.astimezone(timezone.utc)


def error_result(message: str) -> dict:
    return {"content": [{"type": "text", "text": message}], "isError": True}


def list_updates(
    updates: list[dict], arguments: object, now: datetime
) -> dict:
    if not isinstance(arguments, dict):
        return error_result("Параметры list_updates должны быть объектом с полями from и to.")
    try:
        start = parse_instant(arguments.get("from"), "from")
        end = parse_instant(arguments.get("to"), "to")
    except ValueError as error:
        return error_result(f"Неверный период: {error}.")
    if end < start:
        return error_result("Неверный период: to раньше from.")
    records = select_updates(updates, start, end, now)
    return {"content": [{"type": "text", "text": json.dumps(records, ensure_ascii=False)}]}


class MockMcpHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "MockMcp/" + SERVER_VERSION

    def do_POST(self) -> None:
        source = self._source()
        if source is None:
            self._discard_body()
            self._send_not_found()
            return
        payload = self._read_payload()
        if payload is None:
            return
        if "id" not in payload:
            self._send_empty(202)
            return
        request_id = payload["id"]
        method = payload.get("method")
        if method == "initialize":
            self._send_result(request_id, self._initialize(source))
        elif method == "tools/list":
            self._send_result(request_id, self._list_tools())
        elif method == "tools/call":
            params = payload.get("params")
            if not isinstance(params, dict):
                self._send_rpc_error(request_id, -32602, "Invalid params")
                return
            if params.get("name") != TOOL_NAME:
                self._send_rpc_error(
                    request_id, -32602, f"Unknown tool: {params.get('name')}"
                )
                return
            self._send_result(
                request_id,
                list_updates(
                    self.server.datasets[source],
                    params.get("arguments"),
                    datetime.now(timezone.utc),
                ),
            )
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

    def _source(self) -> str | None:
        path = urlsplit(self.path).path
        prefix = "/mcp/"
        if not path.startswith(prefix):
            return None
        source = path[len(prefix):].removesuffix("/")
        return source if source in self.server.datasets else None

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

    def _initialize(self, source: str) -> dict:
        return {
            "protocolVersion": PROTOCOL_VERSION,
            "capabilities": {"tools": {}},
            "serverInfo": {"name": f"mock-{source}", "version": SERVER_VERSION},
        }

    def _list_tools(self) -> dict:
        return {
            "tools": [
                {
                    "name": TOOL_NAME,
                    "description": "Возвращает записи источника за период.",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "from": {
                                "type": "string",
                                "format": "date-time",
                                "description": "Начало периода в ISO-8601, включительно",
                            },
                            "to": {
                                "type": "string",
                                "format": "date-time",
                                "description": "Конец периода в ISO-8601, включительно",
                            },
                        },
                        "required": ["from", "to"],
                    },
                }
            ]
        }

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
    daemon_threads = True
    request_queue_size = 128

    def __init__(self, address: tuple[str, int], datasets: dict[str, list[dict]]):
        super().__init__(address, MockMcpHandler)
        self.datasets = datasets

    def handle_error(self, request: object, client_address: object) -> None:
        if isinstance(sys.exc_info()[1], (ConnectionResetError, BrokenPipeError)):
            return
        super().handle_error(request, client_address)


def port_number(value: str) -> int:
    port = int(value)
    if not 0 <= port <= 65535:
        raise argparse.ArgumentTypeError("порт должен быть от 0 до 65535")
    return port


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Локальный мок-MCP-сервер для наборов docs/mock-data."
    )
    parser.add_argument(
        "--port",
        type=port_number,
        default=DEFAULT_PORT,
        help=f"порт сервера (по умолчанию {DEFAULT_PORT})",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        datasets = load_datasets()
    except ValueError as error:
        print(f"Не удалось загрузить наборы: {error}", file=sys.stderr)
        return 1
    try:
        server = MockMcpServer((HOST, args.port), datasets)
    except OSError as error:
        if error.errno == errno.EADDRINUSE:
            print(
                f"Порт {args.port} на {HOST} уже занят. "
                "Выберите другой порт через --port.",
                file=sys.stderr,
            )
        else:
            print(
                f"Не удалось запустить сервер на {HOST}:{args.port}: {error}",
                file=sys.stderr,
            )
        return 1
    port = server.server_address[1]
    print(f"Мок-MCP-сервер запущен на {HOST}:{port}")
    for source in SOURCES:
        print(f"http://{HOST}:{port}/mcp/{source}")
    print("Остановка: Ctrl+C.", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("Останавливаю сервер.", file=sys.stderr)
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
