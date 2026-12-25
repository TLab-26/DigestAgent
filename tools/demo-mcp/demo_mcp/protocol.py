"""JSON-RPC и выборка обновлений по включительным границам MCP."""

import json
import re
from datetime import UTC, datetime

from .updates import Updates


INITIALIZE = {
    "protocolVersion": "2025-06-18",
    "capabilities": {"tools": {}},
    "serverInfo": {"name": "demo-mcp", "version": "1.0.0"},
}
LIST_UPDATES = {
    "name": "list_updates",
    "description": "Возвращает записи демо-источника за период, включая обе границы.",
    "inputSchema": {
        "type": "object",
        "properties": {
            "from": {"type": "string", "format": "date-time"},
            "to": {"type": "string", "format": "date-time"},
        },
        "required": ["from", "to"],
    },
}


def instant(value: object) -> tuple[datetime, int]:
    if not isinstance(value, str):
        raise ValueError
    value = value.strip()
    date = datetime.fromisoformat(value)
    if date.tzinfo is None:
        date = date.replace(tzinfo=UTC)
    # Instant в Java хранит ещё три знака после микросекунд datetime.
    fraction = re.search(r"[.,](\d+)", value)
    nanos = int(fraction[1].ljust(9, "0")[6:9]) if fraction else 0
    return date.astimezone(UTC), nanos


def list_updates(updates: Updates, arguments: object) -> dict:
    try:
        if not isinstance(arguments, dict):
            raise ValueError
        start = instant(arguments.get("from"))
        end = instant(arguments.get("to"))
        if end < start:
            return tool_error("Конец периода to раньше начала from.")
    except (ValueError, OverflowError):
        return tool_error("Укажите границы from и to в формате ISO-8601.")
    records = [
        entry.as_record()
        for entry in updates.snapshot()
        if start <= (entry.date, 0) <= end
    ]
    return {"content": [{"type": "text", "text": json.dumps(records, ensure_ascii=False)}]}


def tool_error(message: str) -> dict:
    return {"content": [{"type": "text", "text": message}], "isError": True}


def rpc_error(request_id: object, code: int, message: str) -> dict:
    return {"jsonrpc": "2.0", "id": request_id, "error": {"code": code, "message": message}}


def handle_rpc(body: bytes, updates: Updates) -> dict | None:
    try:
        request = json.loads(body)
    except ValueError:
        return rpc_error(None, -32700, "Parse error")
    if (
        not isinstance(request, dict)
        or request.get("jsonrpc") != "2.0"
        or not isinstance(request.get("method"), str)
        or ("id" in request and type(request["id"]) not in (str, int))
    ):
        return rpc_error(None, -32600, "Invalid Request")
    if "id" not in request:
        return None
    request_id = request["id"]
    match request["method"]:
        case "initialize":
            result = INITIALIZE
        case "ping":
            result = {}
        case "tools/list":
            result = {"tools": [LIST_UPDATES]}
        case "tools/call":
            params = request.get("params")
            if not isinstance(params, dict) or params.get("name") != LIST_UPDATES["name"]:
                return rpc_error(request_id, -32602, "Expected list_updates")
            result = list_updates(updates, params.get("arguments"))
        case _:
            return rpc_error(request_id, -32601, "Method not found")
    return {"jsonrpc": "2.0", "id": request_id, "result": result}
