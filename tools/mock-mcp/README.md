# Мок-MCP-сервер

Пакет `mock_mcp` запускает один процесс с MCP-эндпоинтами (по умолчанию их шесть). Сервер отдаёт наборы из [`docs/mock-data`](../../docs/mock-data/README.md), поэтому регистрацию источника, вызов `list_updates` и сбор сводки можно проверить без реальных корпоративных каналов.

## Требования

Нужен Python 3.11 или новее. Сторонние пакеты не используются.

## Структура

- `mock_mcp/config.py` — настройки и проверка переменных окружения.
- `mock_mcp/dates.py` — разбор относительных и абсолютных дат.
- `mock_mcp/data.py` — загрузка наборов и выборка записей.
- `mock_mcp/protocol.py` — ответы MCP `initialize`, `tools/list` и `tools/call`.
- `mock_mcp/server.py` — HTTP-транспорт и класс `MockMcpServer`.
- `mock_mcp/cli.py` — аргументы командной строки и запуск.
- `mock_mcp/__main__.py` — запуск через `python -m mock_mcp`.
- `tests/` — тесты настроек, данных, CLI и HTTP-контракта.

## Запуск

Запуск выполняем из каталога `tools/mock-mcp`:

```bash
cd tools/mock-mcp
python3 -m mock_mcp
```

По умолчанию сервер слушает `127.0.0.1:8091` и печатает адреса источников:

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
python3 -m mock_mcp --port 8092
```

Если порт занят, сервер завершается с кодом 1 и сообщением о занятом порте; другой порт задаётся через `--port` или `MOCK_MCP_PORT`. Наборы читаются один раз при старте. После правки JSON-файлов сервер нужно перезапустить, чтобы он увидел изменения.

## Настройки

Параметры читаются из переменных окружения при старте. Незаданная переменная получает значение по умолчанию.

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `MOCK_MCP_HOST` | `127.0.0.1` | Адрес прослушивания. |
| `MOCK_MCP_PORT` | `8091` | Порт. `--port` приоритетнее переменной. |
| `MOCK_MCP_PROTOCOL_VERSION` | `2025-06-18` | Версия протокола в ответе `initialize`. |
| `MOCK_MCP_SERVER_VERSION` | `1.0.0` | Версия в `serverInfo`. |
| `MOCK_MCP_SOURCES` | `news,jira,ci,mail,jobs,english` | Источники через запятую. Задают эндпоинты и файлы наборов. |
| `MOCK_MCP_DATA_DIR` | `docs/mock-data` | Каталог с JSON-наборами. Относительный путь считается от текущего каталога. |
| `MOCK_MCP_TOOL_NAME` | `list_updates` | Имя инструмента в `tools/list` и `tools/call`. |
| `MOCK_MCP_SHIFT_PATTERN` | `^-(\d+)([mhd])$` | Регулярное выражение относительной даты. Ровно две группы: число и единица. |
| `MOCK_MCP_SHIFT_UNITS` | `{"m":"minutes","h":"hours","d":"days"}` | JSON-объект: единица и параметр `timedelta`. |

Для штатного расписания оставляйте `MOCK_MCP_TOOL_NAME=list_updates`: `DigestScheduleTask` вызывает именно этот инструмент. С другим именем регистрация источника может пройти, но при запуске расписания Java-клиент получит `Unknown tool` и данных не будет.

Пример запуска на другом порту с двумя источниками:

```bash
MOCK_MCP_PORT=8092 MOCK_MCP_SOURCES=news,jira python3 -m mock_mcp
```

Пример своего формата относительных дат:

```bash
MOCK_MCP_SHIFT_PATTERN='^-(\d+)([smhd])$' \
MOCK_MCP_SHIFT_UNITS='{"s":"seconds","m":"minutes","h":"hours","d":"days"}' \
python3 -m mock_mcp
```

Для `MOCK_MCP_SHIFT_UNITS` доступны параметры `timedelta`: `days`, `seconds`, `microseconds`, `milliseconds`, `minutes`, `hours`, `weeks`. Если значение переменной неверно, сервер завершается с кодом 1 и сообщением об ошибке.

## Эндпоинты

| Эндпоинт | Набор |
|---|---|
| `/mcp/news` | `docs/mock-data/news.json` |
| `/mcp/jira` | `docs/mock-data/jira.json` |
| `/mcp/ci` | `docs/mock-data/ci.json` |
| `/mcp/mail` | `docs/mock-data/mail.json` |
| `/mcp/jobs` | `docs/mock-data/jobs.json` |
| `/mcp/english` | `docs/mock-data/english.json` |

Таблица соответствует набору по умолчанию. `MOCK_MCP_SOURCES` заменяет список эндпоинтов и файлов.

## Контракт

Сервер принимает POST-запросы JSON-RPC 2.0 и отвечает в `application/json` без SSE. Один процесс обслуживает запросы в нескольких потоках.

`initialize` возвращает `protocolVersion` из `MOCK_MCP_PROTOCOL_VERSION` (по умолчанию `2025-06-18`), `capabilities.tools` и `serverInfo` с именем `mock-<источник>` и версией из `MOCK_MCP_SERVER_VERSION`. Сервер не выдаёт `Mcp-Session-Id` и не проверяет заголовок `MCP-Protocol-Version`.

`tools/list` возвращает один инструмент с именем из `MOCK_MCP_TOOL_NAME` (по умолчанию `list_updates`) и полями `from` и `to` в схеме. `tools/call` принимает эти даты в ISO-8601 и возвращает один элемент `content` с типом `text`. В его поле `text` лежит JSON-массив записей в порядке файла. `structuredContent` не заполняется.

Границы `from` и `to` включительные и сравниваются с точностью до наносекунд, даже если в ISO-8601 больше шести знаков дробной части. Поля `date` и `updatedAt` пересчитываются от текущего момента UTC при каждом запросе и выводятся в ISO-8601 с часовым поясом; микросекунды сохраняются, если они есть. Почта сохраняет поля `subject`, `from`, `to` и не получает `title`.

Пустой период возвращает `[]` без `isError`. Если `to` раньше `from`, ответ содержит `isError: true` и текст о неверном периоде. Валидное уведомление без `id` получает статус 202 с пустым телом; сообщение с неверным `jsonrpc`, `method` или `id` получает `-32600 Invalid Request`. Значение и тип `id` в ответе совпадают с запросом. Запрос к неизвестному пути получает 404, остальные эндпоинты продолжают работать.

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

Запись «Первый опыт обучения модели классификации текста» (`-14h`) в период не попадает. Поля `date` и `updatedAt` содержат даты с часовым поясом, например `2026-12-08T02:34:40.123456+00:00`.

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

URL `http://127.0.0.1:8091/mcp/news` подходит, когда Java-приложение и мок-сервер запущены на одном хосте. Если приложение работает в контейнере, `127.0.0.1` указывает на сам контейнер, поэтому нужен адрес мок-сервера в сети `digest_network`.

1. Запускаем сервер и оставляем его работать.
2. В чате агента просим: «Подключи MCP-источник "Новости команды" по адресу `http://127.0.0.1:8091/mcp/news`». Агент вызывает `register_mcp_server` с названием и URL. `McpRegistrationService` запрашивает `tools/list`, сохраняет схему инструментов и создаёт источник со статусом `ACTIVE`. Пока сервер не запущен, регистрация завершится ошибкой.
3. Узнаём ID источника через `list_mcp_servers`.
4. Привязываем источник к расписанию. В чате просим создать расписание с нужным источником, либо агент вызывает `create_schedule` с `mcpServerIds`. При запуске `DigestScheduleTask` запрашивает `list_updates` за последние сутки и передаёт записи в LLM.

### Compose

Для приложения в контейнере запускаем мок отдельным контейнером в той же сети. Сеть `digest_network` создаётся при запуске `docker compose up -d`. Команду выполняем из корня репозитория:

```bash
docker run -d --name digest-mock-mcp \
  --network digest_network \
  -e MOCK_MCP_HOST=0.0.0.0 \
  -v "$PWD:/workspace:ro" \
  -w /workspace/tools/mock-mcp \
  python:3.11-slim \
  python -m mock_mcp
```

При регистрации указываем `http://digest-mock-mcp:8091/mcp/news`. Имя `digest-mock-mcp` разрешается внутри `digest_network`; порт наружу публиковать не нужно.

## Тесты

Тесты запускаем из корня репозитория:

```bash
python3 -m unittest discover -s tools/mock-mcp/tests -t tools/mock-mcp
```

Тесты поднимают сервер на свободном порту и проверяют настройки, загрузку данных, CLI, инициализацию, список инструментов, периоды, почту, ошибки, уведомления и эхо `id`.
