#!/usr/bin/env python3
"""Проверки ответов MCP."""

from __future__ import annotations

import json
import unittest
from datetime import datetime, timedelta, timezone

from mock_mcp.config import Settings
from mock_mcp.protocol import list_updates


class ProtocolTests(unittest.TestCase):
    def setUp(self) -> None:
        self.settings = Settings.from_env({})
        self.now = datetime(2026, 1, 1, 12, 0, 0, 123456, tzinfo=timezone.utc)
        self.updates = [{"title": "entry", "date": "-2h", "updatedAt": "-2h"}]

    def test_list_updates_preserves_microseconds(self) -> None:
        moment = self.now - timedelta(hours=2)

        result = list_updates(
            self.updates,
            {"from": moment.isoformat(), "to": moment.isoformat()},
            self.now,
            self.settings,
        )
        records = json.loads(result["content"][0]["text"])

        self.assertEqual(len(records), 1)
        self.assertEqual(records[0]["date"], "2026-01-01T10:00:00.123456+00:00")
        self.assertEqual(
            records[0]["updatedAt"], "2026-01-01T10:00:00.123456+00:00"
        )

    def test_reversed_bounds_distinguish_nanoseconds(self) -> None:
        result = list_updates(
            self.updates,
            {
                "from": "2026-01-01T10:00:00.123456001Z",
                "to": "2026-01-01T10:00:00.123456Z",
            },
            self.now,
            self.settings,
        )

        self.assertTrue(result["isError"])
        self.assertIn("to раньше from", result["content"][0]["text"])

    def test_bounds_after_record_exclude_it_by_nanoseconds(self) -> None:
        result = list_updates(
            self.updates,
            {
                "from": "2026-01-01T10:00:00.123456001Z",
                "to": "2026-01-01T10:00:00.123456001Z",
            },
            self.now,
            self.settings,
        )

        self.assertNotIn("isError", result)
        self.assertEqual(json.loads(result["content"][0]["text"]), [])


if __name__ == "__main__":
    unittest.main()
