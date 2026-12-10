"""Командная строка мок-MCP-сервера."""

from __future__ import annotations

import argparse
import errno
import sys
from collections.abc import Mapping, Sequence

from .config import Settings
from .data import load_datasets
from .server import MockMcpServer


def port_number(value: str) -> int:
    port = int(value)
    if not 0 <= port <= 65535:
        raise argparse.ArgumentTypeError("порт должен быть от 0 до 65535")
    return port


def parse_args(
    settings: Settings, argv: Sequence[str] | None = None
) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        prog="mock-mcp",
        description="Локальный мок-MCP-сервер для наборов docs/mock-data.",
    )
    parser.add_argument(
        "--port",
        type=port_number,
        default=settings.port,
        help=f"порт сервера (по умолчанию {settings.port} или MOCK_MCP_PORT)",
    )
    return parser.parse_args(argv)


def main(
    argv: Sequence[str] | None = None,
    environ: Mapping[str, str] | None = None,
) -> int:
    try:
        settings = Settings.from_env(environ)
    except ValueError as error:
        print(f"Не удалось прочитать настройки: {error}", file=sys.stderr)
        return 1
    args = parse_args(settings, argv)
    try:
        datasets = load_datasets(settings)
    except ValueError as error:
        print(f"Не удалось загрузить наборы: {error}", file=sys.stderr)
        return 1
    try:
        server = MockMcpServer((settings.host, args.port), datasets, settings)
    except OSError as error:
        if error.errno == errno.EADDRINUSE:
            print(
                f"Порт {args.port} на {settings.host} уже занят. "
                "Выберите другой порт через --port или MOCK_MCP_PORT.",
                file=sys.stderr,
            )
        else:
            print(
                f"Не удалось запустить сервер на {settings.host}:{args.port}: {error}",
                file=sys.stderr,
            )
        return 1
    port = server.server_address[1]
    print(f"Мок-MCP-сервер запущен на {settings.host}:{port}")
    for source in settings.sources:
        print(f"http://{settings.host}:{port}/mcp/{source}")
    print("Остановка: Ctrl+C.", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("Останавливаю сервер.", file=sys.stderr)
    finally:
        server.server_close()
    return 0
