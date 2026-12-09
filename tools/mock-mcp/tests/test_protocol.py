#!/usr/bin/env python3
"""Проверки ответов MCP."""

from __future__ import annotations

import json
import unittest
from datetime import datetime, timedelta, timezone

from mock_mcp.config import Settings
from mock_mcp.protocol import list_updates


class ProtocolTests(unittest.TestCase):
    def test_list_updates_preserves_microseconds(self) -> None:
        settings = Settings.from_env({})
        now = datetime(2026, 1, 1, 12, 0, 0, 123456, tzinfo=timezone.utc)
        updates = [{"title": "entry", "date": "-2h", "updatedAt": "-2h"}]
        moment = now - timedelta(hours=2)

        result = list_updates(
            updates,
            {"from": moment.isoformat(), "to": moment.isoformat()},
            now,
            settings,
        )
        records = json.loads(result["content"][0]["text"])

        self.assertEqual(len(records), 1)
        self.assertEqual(records[0]["date"], "2026-01-01T10:00:00.123456+00:00")
        self.assertEqual(
            records[0]["updatedAt"], "2026-01-01T10:00:00.123456+00:00"
        )


if __name__ == "__main__":
    unittest.main()
