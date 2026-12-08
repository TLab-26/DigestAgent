#!/usr/bin/env python3
"""Проверки командной строки и запуска."""

from __future__ import annotations

import contextlib
import io
import socket
import unittest

from mock_mcp.cli import main, parse_args
from mock_mcp.config import Settings


class CliTests(unittest.TestCase):
    def test_occupied_port_reports_clear_error(self) -> None:
        settings = Settings.from_env({})
        with socket.socket() as listener:
            listener.bind((settings.host, 0))
            listener.listen()
            port = listener.getsockname()[1]
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr):
                code = main(["--port", str(port)], {})

        self.assertEqual(code, 1)
        self.assertIn("уже занят", stderr.getvalue())

    def test_cli_port_overrides_environment(self) -> None:
        settings = Settings.from_env({"MOCK_MCP_PORT": "9000"})

        self.assertEqual(parse_args(settings, []).port, 9000)
        self.assertEqual(parse_args(settings, ["--port", "9100"]).port, 9100)


if __name__ == "__main__":
    unittest.main()
