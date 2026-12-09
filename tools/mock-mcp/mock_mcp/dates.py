"""Разбор относительных и абсолютных дат."""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone

from .config import Settings

_EPOCH = datetime(1970, 1, 1, tzinfo=timezone.utc)
_NANOSECONDS_PER_SECOND = 1_000_000_000
_SECONDS_PER_DAY = 86_400
_FRACTION_PATTERN = re.compile(r"[.,](\d+)")


@dataclass(frozen=True, order=True)
class Instant:
    """Момент времени в наносекундах от Unix epoch."""

    epoch_nanoseconds: int

    @classmethod
    def from_datetime(cls, value: datetime) -> Instant:
        if value.tzinfo is None:
            value = value.replace(tzinfo=timezone.utc)
        moment = value.astimezone(timezone.utc)
        delta = moment - _EPOCH
        seconds = delta.days * _SECONDS_PER_DAY + delta.seconds
        return cls(seconds * _NANOSECONDS_PER_SECOND + delta.microseconds * 1_000)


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


def parse_instant(value: object, field: str) -> Instant:
    """Разбирает ISO-8601, сохраняя точность до наносекунд."""
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{field} должен быть датой в ISO-8601")
    text = value.strip()
    if text.endswith(("Z", "z")):
        text = text[:-1] + "+00:00"
    fraction = _FRACTION_PATTERN.search(text)
    extra_nanoseconds = 0
    if fraction is not None:
        digits = fraction.group(1)
        if len(digits) > 6:
            extra_nanoseconds = int(digits[6:9].ljust(3, "0"))
            separator = fraction.group(0)[0]
            text = (
                text[: fraction.start()]
                + separator
                + digits[:6]
                + text[fraction.end() :]
            )
    try:
        moment = datetime.fromisoformat(text)
    except ValueError as error:
        raise ValueError(f"{field} должен быть датой в ISO-8601") from error
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    instant = Instant.from_datetime(moment)
    return Instant(instant.epoch_nanoseconds + extra_nanoseconds)


def format_instant(value: datetime) -> str:
    """Форматирует дату в ISO-8601 с часовым поясом UTC."""
    return value.astimezone(timezone.utc).isoformat()
