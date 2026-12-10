"""Формирование ответов MCP для мок-сервера."""

from __future__ import annotations

import json
from datetime import datetime
from typing import Any

from .config import Settings
from .data import Dataset, select_updates
from .dates import parse_instant


def error_result(message: str) -> dict[str, Any]:
    return {"content": [{"type": "text", "text": message}], "isError": True}


def initialize_result(source: str, settings: Settings) -> dict[str, Any]:
    return {
        "protocolVersion": settings.protocol_version,
        "capabilities": {"tools": {}},
        "serverInfo": {
            "name": f"mock-{source}",
            "version": settings.server_version,
        },
    }


def tools_list_result(settings: Settings) -> dict[str, Any]:
    return {
        "tools": [
            {
                "name": settings.tool_name,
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


def list_updates(
    updates: Dataset,
    arguments: object,
    now: datetime,
    settings: Settings,
) -> dict[str, Any]:
    """Обрабатывает вызов инструмента list_updates."""
    if not isinstance(arguments, dict):
        return error_result(
            f"Параметры {settings.tool_name} должны быть объектом с полями from и to."
        )
    try:
        start = parse_instant(arguments.get("from"), "from")
        end = parse_instant(arguments.get("to"), "to")
    except ValueError as error:
        return error_result(f"Неверный период: {error}.")
    if end < start:
        return error_result("Неверный период: to раньше from.")
    records = select_updates(updates, start, end, now, settings)
    return {
        "content": [
            {"type": "text", "text": json.dumps(records, ensure_ascii=False)}
        ]
    }
