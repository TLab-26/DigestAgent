#!/usr/bin/env python3
"""Проверки загрузки и выборки данных."""

from __future__ import annotations

import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from mock_mcp.config import Settings
from mock_mcp.data import load_datasets, render_record, select_updates
from mock_mcp.dates import Instant


class DataTests(unittest.TestCase):
    def setUp(self) -> None:
        self.settings = Settings.from_env({})

    def test_period_boundaries_are_inclusive(self) -> None:
        now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        updates = [{"title": "entry", "date": "-2h", "updatedAt": "-2h"}]
        start = now - timedelta(hours=2)

        selected = select_updates(
            updates,
            Instant.from_datetime(start),
            Instant.from_datetime(start),
            now,
            self.settings,
        )

        self.assertEqual(len(selected), 1)

    def test_dates_are_recalculated_for_each_request(self) -> None:
        record = {"date": "-2h", "updatedAt": "-2h"}
        first = render_record(
            record, datetime(2026, 1, 1, 12, tzinfo=timezone.utc), self.settings
        )
        second = render_record(
            record, datetime(2026, 1, 1, 13, tzinfo=timezone.utc), self.settings
        )

        self.assertEqual(first["date"], "2026-01-01T10:00:00+00:00")
        self.assertEqual(second["date"], "2026-01-01T11:00:00+00:00")

    def test_environment_selects_sources_and_data_directory(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "custom.json"
            path.write_text(
                json.dumps(
                    {
                        "updates": [
                            {
                                "title": "custom",
                                "body": "body",
                                "date": "-1h",
                                "updatedAt": "-1h",
                                "link": "https://mock.local/custom",
                            }
                        ]
                    }
                ),
                encoding="utf-8",
            )
            settings = Settings.from_env(
                {
                    "MOCK_MCP_SOURCES": "custom",
                    "MOCK_MCP_DATA_DIR": directory,
                }
            )
            datasets = load_datasets(settings)

        self.assertEqual(list(datasets), ["custom"])
        self.assertEqual(datasets["custom"][0]["title"], "custom")


if __name__ == "__main__":
    unittest.main()
