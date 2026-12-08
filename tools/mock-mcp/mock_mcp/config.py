"""Настройки мок-MCP-сервера из переменных окружения."""

from __future__ import annotations

import json
import os
import re
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8091
DEFAULT_PROTOCOL_VERSION = "2025-06-18"
DEFAULT_SERVER_VERSION = "1.0.0"
DEFAULT_SOURCES = ("news", "jira", "ci", "mail", "jobs", "english")
DEFAULT_DATA_DIR = Path(__file__).resolve().parents[3] / "docs" / "mock-data"
DEFAULT_TOOL_NAME = "list_updates"
DEFAULT_SHIFT_PATTERN = r"^-(\d+)([mhd])$"
DEFAULT_SHIFT_UNITS = {"m": "minutes", "h": "hours", "d": "days"}

SOURCE_NAME_PATTERN = re.compile(r"^[A-Za-z0-9_-]+$")
TOOL_NAME_PATTERN = re.compile(r"^[A-Za-z0-9_-]+$")
TIMEDELTA_UNITS = frozenset(
    {
        "days",
        "seconds",
        "microseconds",
        "milliseconds",
        "minutes",
        "hours",
        "weeks",
    }
)


@dataclass(frozen=True)
class Settings:
    """Параметры запуска и протокола мок-сервера."""

    host: str
    port: int
    protocol_version: str
    server_version: str
    sources: tuple[str, ...]
    data_dir: Path
    tool_name: str
    shift_pattern: re.Pattern[str]
    shift_units: Mapping[str, str]

    @classmethod
    def from_env(cls, environ: Mapping[str, str] | None = None) -> Settings:
        env = os.environ if environ is None else environ
        return cls(
            host=_read_text(env, "MOCK_MCP_HOST", DEFAULT_HOST),
            port=_read_port(env),
            protocol_version=_read_text(
                env, "MOCK_MCP_PROTOCOL_VERSION", DEFAULT_PROTOCOL_VERSION
            ),
            server_version=_read_text(
                env, "MOCK_MCP_SERVER_VERSION", DEFAULT_SERVER_VERSION
            ),
            sources=_read_sources(env),
            data_dir=_read_data_dir(env),
            tool_name=_read_tool_name(env),
            shift_pattern=_read_shift_pattern(env),
            shift_units=_read_shift_units(env),
        )


def _read_text(env: Mapping[str, str], name: str, default: str) -> str:
    value = env.get(name)
    if value is None:
        return default
    text = value.strip()
    if not text:
        raise ValueError(f"{name} не должен быть пустым")
    return text


def _read_port(env: Mapping[str, str]) -> int:
    value = env.get("MOCK_MCP_PORT")
    if value is None:
        return DEFAULT_PORT
    try:
        port = int(value)
    except ValueError as error:
        raise ValueError("MOCK_MCP_PORT должен быть целым числом") from error
    if not 0 <= port <= 65535:
        raise ValueError("MOCK_MCP_PORT должен быть от 0 до 65535")
    return port


def _read_sources(env: Mapping[str, str]) -> tuple[str, ...]:
    value = env.get("MOCK_MCP_SOURCES")
    if value is None:
        return DEFAULT_SOURCES
    sources = tuple(source.strip() for source in value.split(",") if source.strip())
    if not sources:
        raise ValueError("MOCK_MCP_SOURCES должен содержать хотя бы один источник")
    for source in sources:
        if not SOURCE_NAME_PATTERN.fullmatch(source):
            raise ValueError(
                f"Источник {source!r} должен содержать только буквы, цифры, _ или -"
            )
    if len(set(sources)) != len(sources):
        raise ValueError("MOCK_MCP_SOURCES не должен содержать повторов")
    return sources


def _read_data_dir(env: Mapping[str, str]) -> Path:
    value = env.get("MOCK_MCP_DATA_DIR")
    if value is None:
        return DEFAULT_DATA_DIR
    text = value.strip()
    if not text:
        raise ValueError("MOCK_MCP_DATA_DIR не должен быть пустым")
    return Path(text).expanduser()


def _read_tool_name(env: Mapping[str, str]) -> str:
    name = _read_text(env, "MOCK_MCP_TOOL_NAME", DEFAULT_TOOL_NAME)
    if not TOOL_NAME_PATTERN.fullmatch(name):
        raise ValueError(
            "MOCK_MCP_TOOL_NAME должен содержать только буквы, цифры, _ или -"
        )
    return name


def _read_shift_pattern(env: Mapping[str, str]) -> re.Pattern[str]:
    text = _read_text(env, "MOCK_MCP_SHIFT_PATTERN", DEFAULT_SHIFT_PATTERN)
    try:
        pattern = re.compile(text)
    except re.error as error:
        raise ValueError(
            f"MOCK_MCP_SHIFT_PATTERN содержит неверное выражение: {error}"
        ) from error
    if pattern.groups != 2:
        raise ValueError(
            "MOCK_MCP_SHIFT_PATTERN должен содержать ровно две группы: число и единицу"
        )
    return pattern


def _read_shift_units(env: Mapping[str, str]) -> dict[str, str]:
    value = env.get("MOCK_MCP_SHIFT_UNITS")
    if value is None:
        return dict(DEFAULT_SHIFT_UNITS)
    try:
        units = json.loads(value)
    except json.JSONDecodeError as error:
        raise ValueError("MOCK_MCP_SHIFT_UNITS должен быть JSON-объектом") from error
    if not isinstance(units, dict) or not units:
        raise ValueError("MOCK_MCP_SHIFT_UNITS должен быть непустым JSON-объектом")
    validated: dict[str, str] = {}
    for unit, keyword in units.items():
        if not isinstance(unit, str) or not unit:
            raise ValueError(
                "Ключи MOCK_MCP_SHIFT_UNITS должны быть непустыми строками"
            )
        if not isinstance(keyword, str) or keyword not in TIMEDELTA_UNITS:
            raise ValueError(
                f"Единица {unit!r} должна ссылаться на параметр timedelta: "
                + ", ".join(sorted(TIMEDELTA_UNITS))
            )
        validated[unit] = keyword
    return validated
