# Мок-MCP-сервер

`tools/mock-mcp/server.py` запускает один процесс с шестью MCP-эндпоинтами. Сервер отдаёт наборы из [`docs/mock-data`](../../docs/mock-data/README.md), поэтому регистрацию источника, вызов `list_updates` и сбор сводки можно проверить без реальных корпоративных каналов.

## Требования

Нужен Python 3.11 или новее. Сторонние пакеты не используются.

## Запуск

Команды из этой инструкции выполняем из корня репозитория.

```bash
python3 tools/mock-mcp/server.py
```

Сервер слушает `127.0.0.1:8091` и печатает шесть адресов:

```text
http://127.0.0.1:8091/mcp/news
http://127.0.0.1:8091/mcp/jira
http://127.0.0.1:8091/mcp/ci
http://127.0.0.1:8091/mcp/mail
http://127.0.0.1:8091/mcp/jobs
http://127.0.0.1:8091/mcp/english
```

Другой порт указываем через `--port`:

```bash
python3 tools/mock-mcp/server.py --port 8092
```

Если порт занят, сервер завершается с кодом 1 и сообщением о занятом порте. Наборы читаются один раз при старте. После правки JSON-файлов сервер нужно перезапустить, чтобы он увидел изменения.

## Эндпоинты

| Эндпоинт | Набор |
|---|---|
| `/mcp/news` | `docs/mock-data/news.json` |
| `/mcp/jira` | `docs/mock-data/jira.json` |
| `/mcp/ci` | `docs/mock-data/ci.json` |
| `/mcp/mail` | `docs/mock-data/mail.json` |
| `/mcp/jobs` | `docs/mock-data/jobs.json` |
| `/mcp/english` | `docs/mock-data/english.json` |

## Контракт

Сервер принимает POST-запросы JSON-RPC 2.0 и отвечает в `application/json` без SSE. Один процесс обслуживает запросы в нескольких потоках.

`initialize` возвращает `protocolVersion` `2025-06-18`, `capabilities.tools` и `serverInfo` с именем `mock-<источник>`. Сервер не выдаёт `Mcp-Session-Id` и не проверяет заголовок `MCP-Protocol-Version`.

`tools/list` возвращает один инструмент `list_updates` с полями `from` и `to` в схеме. `tools/call` принимает эти даты в ISO-8601 и возвращает один элемент `content` с типом `text`. В его поле `text` лежит JSON-массив записей в порядке файла. `structuredContent` не заполняется.

Границы `from` и `to` включительные. Поля `date` и `updatedAt` пересчитываются от текущего момента UTC при каждом запросе и выводятся в ISO-8601 с часовым поясом. Почта сохраняет поля `subject`, `from`, `to` и не получает `title`.

Пустой период возвращает `[]` без `isError`. Если `to` раньше `from`, ответ содержит `isError: true` и текст о неверном периоде. Уведомление без `id` получает статус 202 с пустым телом. Значение и тип `id` в ответе совпадают с запросом. Запрос к неизвестному пути получает 404, остальные эндпоинты продолжают работать.

## Проверка через curl

### initialize

```bash
curl -s http://127.0.0.1:8091/mcp/news \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1.0"}}}'
```

Ожидаемый ответ:

```json
{"jsonrpc": "2.0", "id": 1, "result": {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}}, "serverInfo": {"name": "mock-news", "version": "1.0.0"}}}
```

### tools/call за последние 13 часов

```bash
python3 - <<'PY' | curl -s http://127.0.0.1:8091/mcp/news \
  -H 'Content-Type: application/json' -d @-
import json
from datetime import datetime, timedelta, timezone

now = datetime.now(timezone.utc)
print(json.dumps({
    "jsonrpc": "2.0",
    "id": 3,
    "method": "tools/call",
    "params": {
        "name": "list_updates",
        "arguments": {
            "from": (now - timedelta(hours=13)).isoformat(),
            "to": now.isoformat(),
        },
    },
}))
PY
```

В поле `result.content[0].text` будет JSON-массив из двух записей:

- «Настроили деплой сайта на внешний хостинг» (`-6h`);
- «Запустили ночную проверку метрик модели» (`-12h`).

Запись «Первый опыт обучения модели классификации текста» (`-14h`) в период не попадает. Поля `date` и `updatedAt` содержат даты с часовым поясом, например `2026-12-08T02:34:40+00:00`.

### Пустой период

```bash
python3 - <<'PY' | curl -s http://127.0.0.1:8091/mcp/news \
  -H 'Content-Type: application/json' -d @-
import json
from datetime import datetime, timedelta, timezone

now = datetime.now(timezone.utc)
print(json.dumps({
    "jsonrpc": "2.0",
    "id": 4,
    "method": "tools/call",
    "params": {
        "name": "list_updates",
        "arguments": {
            "from": (now - timedelta(hours=48)).isoformat(),
            "to": (now - timedelta(hours=24)).isoformat(),
        },
    },
}))
PY
```

Ожидаемый фрагмент ответа: `"text": "[]"`. Поля `isError` в ответе нет.

### Почта

```bash
python3 - <<'PY' | curl -s http://127.0.0.1:8091/mcp/mail \
  -H 'Content-Type: application/json' -d @-
import json
from datetime import datetime, timedelta, timezone

now = datetime.now(timezone.utc)
print(json.dumps({
    "jsonrpc": "2.0",
    "id": 5,
    "method": "tools/call",
    "params": {
        "name": "list_updates",
        "arguments": {
            "from": (now - timedelta(hours=27)).isoformat(),
            "to": now.isoformat(),
        },
    },
}))
PY
```

Записи содержат `subject`, `from`, `to`, `body`, `date`, `updatedAt` и `link`. Поля `title` у почты нет.

## Подключение к DigestAgent

1. Запускаем сервер и оставляем его работать.
2. В чате агента просим: «Подключи MCP-источник "Новости команды" по адресу `http://127.0.0.1:8091/mcp/news`». Агент вызывает `register_mcp_server` с названием и URL. `McpRegistrationService` запрашивает `tools/list`, сохраняет схему инструментов и создаёт источник со статусом `ACTIVE`. Пока сервер не запущен, регистрация завершится ошибкой.
3. Узнаём ID источника через `list_mcp_servers`.
4. Привязываем источник к расписанию. В чате просим создать расписание с нужным источником, либо агент вызывает `create_schedule` с `mcpServerIds`. При запуске `DigestScheduleTask` запрашивает `list_updates` за последние сутки и передаёт записи в LLM.

## Тесты

```bash
python3 -m unittest discover -s tools/mock-mcp
```

Тесты поднимают сервер на свободном порту и проверяют инициализацию, список инструментов, периоды, почту, ошибки, уведомления и эхо `id`.
