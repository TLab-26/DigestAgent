#!/usr/bin/env python3
"""Проверки настроек из переменных окружения."""

from __future__ import annotations

import unittest
from datetime import timedelta
from pathlib import Path

from mock_mcp.config import DEFAULT_DATA_DIR, DEFAULT_SOURCES, Settings
from mock_mcp.dates import parse_shift


class SettingsTests(unittest.TestCase):
    def test_environment_defaults_match_previous_behavior(self) -> None:
        settings = Settings.from_env({})

        self.assertEqual(settings.host, "127.0.0.1")
        self.assertEqual(settings.port, 8091)
        self.assertEqual(settings.protocol_version, "2025-06-18")
        self.assertEqual(settings.server_version, "1.0.0")
        self.assertEqual(settings.sources, DEFAULT_SOURCES)
        self.assertEqual(settings.data_dir, DEFAULT_DATA_DIR)
        self.assertEqual(settings.tool_name, "list_updates")
        self.assertEqual(settings.shift_pattern.pattern, r"^-(\d+)([mhd])$")
        self.assertEqual(
            dict(settings.shift_units),
            {"m": "minutes", "h": "hours", "d": "days"},
        )

    def test_environment_overrides_settings(self) -> None:
        settings = Settings.from_env(
            {
                "MOCK_MCP_HOST": "0.0.0.0",
                "MOCK_MCP_PORT": "9000",
                "MOCK_MCP_PROTOCOL_VERSION": "2025-03-26",
                "MOCK_MCP_SERVER_VERSION": "2.0.0",
                "MOCK_MCP_SOURCES": "news, custom",
                "MOCK_MCP_DATA_DIR": "/tmp/mock-data",
                "MOCK_MCP_TOOL_NAME": "fetch_updates",
                "MOCK_MCP_SHIFT_PATTERN": r"^-(\d+)([sm])$",
                "MOCK_MCP_SHIFT_UNITS": '{"s": "seconds", "m": "minutes"}',
            }
        )

        self.assertEqual(settings.host, "0.0.0.0")
        self.assertEqual(settings.port, 9000)
        self.assertEqual(settings.protocol_version, "2025-03-26")
        self.assertEqual(settings.server_version, "2.0.0")
        self.assertEqual(settings.sources, ("news", "custom"))
        self.assertEqual(settings.data_dir, Path("/tmp/mock-data"))
        self.assertEqual(settings.tool_name, "fetch_updates")
        self.assertEqual(parse_shift("-30s", settings), timedelta(seconds=-30))
        self.assertEqual(parse_shift("-2m", settings), timedelta(minutes=-2))

    def test_invalid_environment_is_rejected(self) -> None:
        cases = {
            "non-numeric port": {"MOCK_MCP_PORT": "abc"},
            "port out of range": {"MOCK_MCP_PORT": "70000"},
            "empty sources": {"MOCK_MCP_SOURCES": " , "},
            "source with slash": {"MOCK_MCP_SOURCES": "../secret"},
            "duplicate sources": {"MOCK_MCP_SOURCES": "news,news"},
            "empty host": {"MOCK_MCP_HOST": "  "},
            "empty tool name": {"MOCK_MCP_TOOL_NAME": "  "},
            "tool name with space": {"MOCK_MCP_TOOL_NAME": "fetch updates"},
            "invalid pattern": {"MOCK_MCP_SHIFT_PATTERN": "("},
            "pattern without groups": {"MOCK_MCP_SHIFT_PATTERN": r"^-\d+[h]$"},
            "invalid units json": {"MOCK_MCP_SHIFT_UNITS": "not-json"},
            "empty units": {"MOCK_MCP_SHIFT_UNITS": "{}"},
            "unknown timedelta unit": {
                "MOCK_MCP_SHIFT_UNITS": '{"h": "fortnights"}'
            },
            "empty data dir": {"MOCK_MCP_DATA_DIR": " "},
        }
        for name, env in cases.items():
            with self.subTest(name):
                with self.assertRaises(ValueError):
                    Settings.from_env(env)


if __name__ == "__main__":
    unittest.main()
