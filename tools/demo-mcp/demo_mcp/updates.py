"""Обновления одной демонстрации. У исходных записей возраст постоянный."""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from threading import Lock
from uuid import uuid4


@dataclass(frozen=True)
class Update:
    title: str
    body: str
    date: datetime
    link: str

    def as_record(self) -> dict[str, str]:
        stamp = self.date.isoformat()
        return {
            "title": self.title,
            "body": self.body,
            "date": stamp,
            "updatedAt": stamp,
            "link": self.link,
        }


def initial_updates(now: datetime) -> list[Update]:
    # Три последовательные сборки из docs/mock-data/ci.json.
    return [
        Update(
            "Бот 1.4.0-rc1",
            "Первый кандидат в релиз бота 1.4.0. Собран успешно, прошёл основные "
            "проверки. Перед финальным релизом запланированы дополнительные тесты.",
            now - timedelta(hours=3),
            "https://mock.local/ci/build-545",
        ),
        Update(
            "Бот 1.4.0-rc2",
            "Второй кандидат в релиз бота 1.4.0. После исправления интеграционных "
            "тестов сборка успешна. Готов к финальной проверке.",
            now - timedelta(hours=2),
            "https://mock.local/ci/build-548",
        ),
        Update(
            "Бот 1.4.0",
            "Финальная сборка бота 1.4.0 перед релизом, прошла успешно. Релиз готов к выкатке.",
            now - timedelta(hours=1),
            "https://mock.local/ci/build-551",
        ),
    ]


def utc_now() -> datetime:
    return datetime.now(UTC)


class Updates:
    def __init__(self, clock: Callable[[], datetime] = utc_now):
        self._clock = clock
        self._added: list[Update] = []
        self._lock = Lock()

    def snapshot(self) -> list[Update]:
        with self._lock:
            return initial_updates(self._clock()) + self._added

    def add(self, title: str, body: str) -> None:
        title, body = title.strip(), body.strip()
        if not title or not body:
            raise ValueError("Заполните заголовок и текст записи.")
        with self._lock:
            self._added.append(
                Update(title, body, self._clock(), f"https://demo.local/updates/{uuid4()}")
            )
