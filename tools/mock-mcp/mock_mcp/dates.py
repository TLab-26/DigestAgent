"""Разбор относительных и абсолютных дат."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone

from .config import Settings


def parse_shift(value: str, settings: Settings) -> timedelta:
    """Преобразует запись вида ``-2h`` в отрицательный timedelta."""
    match = settings.shift_pattern.fullmatch(value.strip())
    if match is None:
        raise ValueError("значение не соответствует MOCK_MCP_SHIFT_PATTERN")
    try:
        amount = int(match.group(1))
    except ValueError as error:
        raise ValueError(
            "первая группа MOCK_MCP_SHIFT_PATTERN должна быть целым числом"
        ) from error
    unit = match.group(2)
    keyword = settings.shift_units.get(unit)
    if keyword is None:
        raise ValueError(f"неизвестная единица {unit!r}")
    try:
        delta = timedelta(**{keyword: amount})
    except OverflowError as error:
        raise ValueError("относительная дата выходит за допустимый диапазон") from error
    return -delta


def parse_instant(value: object, field: str) -> datetime:
    """Разбирает ISO-8601 и приводит дату к UTC."""
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{field} должен быть датой в ISO-8601")
    text = value.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        moment = datetime.fromisoformat(text)
    except ValueError as error:
        raise ValueError(f"{field} должен быть датой в ISO-8601") from error
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.astimezone(timezone.utc)


def format_instant(value: datetime) -> str:
    """Форматирует дату в ISO-8601 с часовым поясом UTC."""
    return value.astimezone(timezone.utc).replace(microsecond=0).isoformat()
