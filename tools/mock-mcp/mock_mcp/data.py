"""Загрузка наборов и выборка записей за период."""

from __future__ import annotations

import json
from datetime import datetime
from typing import Any, TypeAlias

from .config import Settings
from .dates import Instant, format_instant, parse_shift

Update: TypeAlias = dict[str, Any]
Dataset: TypeAlias = list[Update]
Datasets: TypeAlias = dict[str, Dataset]


def load_datasets(settings: Settings) -> Datasets:
    """Читает и проверяет наборы источников, перечисленных в настройках."""
    datasets: Datasets = {}
    for source in settings.sources:
        path = settings.data_dir / f"{source}.json"
        try:
            payload = json.loads(path.read_text(encoding="utf-8"))
        except OSError as error:
            raise ValueError(f"не удалось прочитать набор {path}: {error}") from error
        except json.JSONDecodeError as error:
            raise ValueError(
                f"набор {path} содержит некорректный JSON: {error}"
            ) from error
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
                    parse_shift(value, settings)
                except ValueError as error:
                    raise ValueError(
                        f"в записи {index} набора {path} поле {field}: {error}"
                    ) from error
        datasets[source] = updates
    return datasets


def render_record(record: Update, now: datetime, settings: Settings) -> Update:
    """Пересчитывает относительные даты записи от текущего момента."""
    rendered = dict(record)
    for field in ("date", "updatedAt"):
        rendered[field] = format_instant(now + parse_shift(record[field], settings))
    return rendered


def select_updates(
    updates: Dataset,
    start: Instant,
    end: Instant,
    now: datetime,
    settings: Settings,
) -> Dataset:
    """Возвращает записи, попавшие в период включительно."""
    selected: Dataset = []
    for record in updates:
        moment = Instant.from_datetime(now + parse_shift(record["date"], settings))
        if start <= moment <= end:
            selected.append(render_record(record, now, settings))
    return selected
