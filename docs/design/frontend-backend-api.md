# Контракт фронтенда и бэкенда

Целевой контракт HTTP API чата, сводок и расписаний. [Задача № 89](https://github.com/TLab-26/DigestAgent/issues/89).

## Общие правила

| Параметр | Значение |
|---|---|
| Базовый путь | `/api` |
| Формат | JSON (`application/json`, UTF-8) |
| Кеширование | `Cache-Control: no-store` |

По решению заказчика в MVP авторизация отсутствует ([Q-13](../project/open-questions.md#q-13)).

Для отсутствующего объекта или объекта другого пользователя возвращается `404 Not Found`. При недоступности БД возвращается `503 SERVICE_UNAVAILABLE`.

| Значение | Формат |
|---|---|
| ID записи | Строка с положительным `int64`, например `"42"` |
| `requestId` | UUID, который бэкенд назначает запросу к агенту или на генерацию сводки |
| `sequence` | Строка с положительным `int64`. Номер элемента в диалоге, начиная с `"1"`. |
| Дата и время | ISO 8601, UTC, суффикс `Z`. Доли секунды допустимы. |
| Часовой пояс | Идентификатор IANA, например `Europe/Samara` |
| Пустой массив | `[]` |
| Отсутствующее значение | `null`, если для поля не указано исключение |

Имена полей: `camelCase`.

Для неизвестных полей и параметров запроса, неверных типов данных или формата ID возвращается `400 VALIDATION_ERROR`.

Для `content` и `promptTemplate` отдельный предел числа символов не установлен.

Ответы агента и сводки отображаются в Markdown без поддержки HTML и выполнения скриптов. Разрешены относительные ссылки интерфейса и HTTP(S)-ссылки. Даты отображаются в часовом поясе из ответа API.

## Операции

| Операция | Метод и URL | HTTP-статус | Тело ответа |
|---|---|---|---|
| [Создание диалога](#post-apisessions) | `POST /api/sessions` | `201 Created` | `Session` |
| [Список диалогов](#get-apisessions) | `GET /api/sessions` | `200 OK` | `Page<Session>` |
| [Диалог](#get-apisessionssessionid) | `GET /api/sessions/{sessionId}` | `200 OK` | `Session` |
| [Отправка сообщения](#post-apisessionssessionidrequests) | `POST /api/sessions/{sessionId}/requests` | `202 Accepted` | `ChatRequest` |
| [Состояние запроса](#get-apisessionssessionidrequestsrequestid) | `GET /api/sessions/{sessionId}/requests/{requestId}` | `200 OK` | `ChatRequest` |
| [История диалога](#get-apisessionssessionidmessages) | `GET /api/sessions/{sessionId}/messages` | `200 OK` | `HistoryPage` |
| [Создание разовой сводки](#post-apidigests) | `POST /api/digests` | `202 Accepted` | `DigestRequest` |
| [Состояние генерации](#get-apidigestsrequestsrequestid) | `GET /api/digests/requests/{requestId}` | `200 OK` | `DigestRequest` |
| [Список сводок](#get-apidigests) | `GET /api/digests` | `200 OK` | `Page<DigestSummary>` |
| [Сводка](#get-apidigestsdigestid) | `GET /api/digests/{digestId}` | `200 OK` | `DigestDetail` |
| [Создание расписания](#post-apischedules) | `POST /api/schedules` | `201 Created` | `Schedule` |
| [Список расписаний](#get-apischedules) | `GET /api/schedules` | `200 OK` | `Page<Schedule>` |
| [Расписание](#get-apischedulesscheduleid) | `GET /api/schedules/{scheduleId}` | `200 OK` | `Schedule` |
| [Источники для выбора в форме](#get-apisources) | `GET /api/sources` | `200 OK` | `Page<Source>` |

Разовую сводку и расписание можно создать через чат или интерфейс. Изменение расписаний, подключение источников и поиск по истории выполняются через чат.

## Диалоги

### POST /api/sessions

Создаёт пустой диалог.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `title` | JSON | Строка или `null` | Нет | До 255 символов после удаления пробелов по краям. Пустое значение, `null` и отсутствие поля равнозначны. |

Тело запроса передаётся в JSON.

**Пример запроса**

```http
POST /api/sessions
Content-Type: application/json

{
  "title": "Релизы Aurora"
}
```

**Ответ**

`201 Created` · [`Session`](#session)

```json
{
  "id": "7",
  "title": "Релизы Aurora",
  "createdAt": "2026-12-04T04:59:50Z",
  "updatedAt": "2026-12-04T04:59:50Z",
  "timezone": "Europe/Samara",
  "latestRequest": null
}
```

Бэкенд назначает диалогу `id`. Каждый успешно обработанный POST создаёт новый диалог.

При отсутствии названия диалог получает `"Новый диалог"`. Только в этом случае модель формирует название по первому сообщению пользователя при первом успешном ответе. Пробелы по краям удаляются, результат ограничивается 255 символами. Если модель вернула пустой текст или ошибку, остаётся `"Новый диалог"`, а ответ агента возвращается как обычно. Название от пользователя модель не заменяет. После первого успешного ответа автоматического переименования нет.

К моменту первого `succeeded` итоговое название доступно через `GET /api/sessions/{sessionId}`. Фронтенд перечитывает диалог и обновляет название в списке.

Создание диалога не запускает LLM.

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный JSON, тип поля, название длиннее 255 символов, неизвестное поле или query-параметр. | [Запрос и ответ](#example-validation-post-sessions) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | У тела запроса тип содержимого, отличный от `application/json`. | [JSON](#example-unsupported-media-type) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-post-sessions"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
POST /api/sessions
Content-Type: application/json

{
  "title": 42
}
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "title",
        "message": "Ожидается строка или null."
      }
    ]
  }
}
```

### GET /api/sessions

Возвращает диалоги в порядке убывания числового `id`.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `limit` | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| `cursor` | Query | Строка | Нет | `nextCursor` предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions?limit=1
```

**Ответ**

`200 OK` · [`Page<Session>`](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "7",
      "title": "Релизы Aurora",
      "createdAt": "2026-12-04T04:59:50Z",
      "updatedAt": "2026-12-04T05:00:04Z",
      "timezone": "Europe/Samara",
      "latestRequest": {
        "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
        "sessionId": "7",
        "status": "succeeded",
        "userMessageId": "101",
        "assistantMessageId": "102",
        "createdAt": "2026-12-04T05:00:00Z",
        "updatedAt": "2026-12-04T05:00:04Z",
        "error": null
      }
    }
  ],
  "nextCursor": "7"
}
```

**Пример пагинации**

В списке четыре диалога с ID `9`, `7`, `4` и `2`.

1. Фронтенд вызывает `GET /api/sessions?limit=2`. Бэкенд читает до трёх записей (`limit + 1`). В `items` возвращает диалоги `9` и `7`. Третья запись (`4`) означает, что есть следующая порция, поэтому бэкенд возвращает `nextCursor: "7"` по последнему диалогу в `items`.
2. Фронтенд вызывает `GET /api/sessions?limit=2&cursor=7`. Бэкенд выбирает записи с `id < 7` и возвращает диалоги `4` и `2`. Третьей записи нет, поэтому `nextCursor` равен `null`.

`latestRequest` сообщает состояние последнего принятого запроса. Поле позволяет узнать статус запроса без отдельного GET для каждого диалога. `null` означает, что запросов ещё не было. Текст сообщений загружается через `GET /api/sessions/{sessionId}/messages`.

Пустой список:

```json
{
  "items": [],
  "nextCursor": null
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `limit`, тип параметра, непустое тело GET или неизвестный параметр. | [Запрос и ответ](#example-validation-get-sessions) |
| 400 | `INVALID_CURSOR` | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-sessions"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/sessions?limit=0
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "limit",
        "message": "Укажите целое число от 1 до 100."
      }
    ]
  }
}
```

### GET /api/sessions/{sessionId}

Возвращает метаданные диалога и состояние последнего принятого запроса.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `sessionId` | Путь | ID | Да | ID диалога. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions/7
```

**Ответ**

`200 OK` · [`Session`](#session)

```json
{
  "id": "7",
  "title": "Релизы Aurora",
  "createdAt": "2026-12-04T04:59:50Z",
  "updatedAt": "2026-12-04T05:00:04Z",
  "timezone": "Europe/Samara",
  "latestRequest": {
    "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
    "sessionId": "7",
    "status": "succeeded",
    "userMessageId": "101",
    "assistantMessageId": "102",
    "createdAt": "2026-12-04T05:00:00Z",
    "updatedAt": "2026-12-04T05:00:04Z",
    "error": null
  }
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный формат `sessionId`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-session) |
| 404 | `SESSION_NOT_FOUND` | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-session"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/sessions/not-an-id
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "sessionId",
        "message": "ID должен быть положительным целым числом."
      }
    ]
  }
}
```

## Запросы к агенту

### POST /api/sessions/{sessionId}/requests

Сохраняет сообщение пользователя и ставит его на обработку агентом.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `sessionId` | Путь | ID | Да | ID диалога. |
| `content` | JSON | Строка | Да | Непустая после удаления пробелов по краям. Отдельного предела числа символов нет. |

Тело запроса передаётся в JSON.

**Пример запроса**

```http
POST /api/sessions/7/requests
Content-Type: application/json

{
  "content": "Какие источники подключены?"
}
```

**Ответ**

`202 Accepted` · [`ChatRequest`](#chatrequest)

```json
{
  "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
  "sessionId": "7",
  "status": "queued",
  "userMessageId": "101",
  "assistantMessageId": null,
  "createdAt": "2026-12-04T05:00:00Z",
  "updatedAt": "2026-12-04T05:00:00Z",
  "error": null
}
```

Бэкенд сохраняет сообщение и запрос, затем возвращает `202 Accepted` с `sessionId` и `requestId`. Если обработчик временно недоступен, запрос остаётся в очереди.

Чтобы узнать состояние запроса, клиент подставляет `sessionId` и `requestId` из тела ответа на POST в путь [`GET /api/sessions/{sessionId}/requests/{requestId}`](#get-apisessionssessionidrequestsrequestid). При `succeeded` поле `assistantMessageId` указывает на ответ агента в истории. При `failed` поле `assistantMessageId` равно `null`, а объект `error` содержит код и описание ошибки. Сообщение пользователя и сохранённые результаты вызовов инструментов остаются в истории. [Пример ответа при сбое модели](#example-chat-llm-failed).

В одном диалоге одновременно принимается только один запрос к агенту. Ошибка отдельного инструмента может появиться в истории как [результат вызова](#example-chat-tool-error), пока агент продолжает обработку.

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный JSON или ID диалога, пустой `content`, неверный тип или неизвестное поле либо параметр. | [Запрос и ответ](#example-validation-post-chat-request) |
| 404 | `SESSION_NOT_FOUND` | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 409 | `REQUEST_IN_PROGRESS` | В диалоге есть другой принятый запрос `queued` или `running`. Новое сообщение не сохраняется. | [JSON](#example-request-in-progress) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Тело запроса не имеет типа `application/json`. | [JSON](#example-unsupported-media-type) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-post-chat-request"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
POST /api/sessions/7/requests
Content-Type: application/json

{
  "content": "   "
}
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "content",
        "message": "Сообщение не должно быть пустым."
      }
    ]
  }
}
```

### GET /api/sessions/{sessionId}/requests/{requestId}

Возвращает состояние ранее принятого сообщения.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `sessionId` | Путь | ID | Да | ID диалога. |
| `requestId` | Путь | UUID | Да | ID запроса к агенту. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions/7/requests/17453c74-1e77-4f88-8231-1d5bc8eebc92
```

**Ответ**

`200 OK` · [`ChatRequest`](#chatrequest)

```json
{
  "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
  "sessionId": "7",
  "status": "succeeded",
  "userMessageId": "101",
  "assistantMessageId": "102",
  "createdAt": "2026-12-04T05:00:00Z",
  "updatedAt": "2026-12-04T05:00:04Z",
  "error": null
}
```

Query-параметров нет. Для `queued`, `running`, `succeeded` и `failed` HTTP-статус одинаков: `200 OK`. При `succeeded` поле `assistantMessageId` указывает на итоговое сообщение в истории. Этот GET не запускает и не повторяет обработку.

Ошибка обработки также возвращается с `200 OK`. Возможны `AGENT_FAILED` и `REQUEST_INTERRUPTED`, подробнее в [ChatRequest](#chatrequest).

<a id="example-chat-llm-failed"></a>

**Пример сбоя LLM**

После отправки сообщения модель не ответила. Запрос состояния `GET /api/sessions/7/requests/17453c74-1e77-4f88-8231-1d5bc8eebc92` возвращает `200 OK` с таким телом.

```json
{
  "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
  "sessionId": "7",
  "status": "failed",
  "userMessageId": "101",
  "assistantMessageId": null,
  "createdAt": "2026-12-04T05:00:00Z",
  "updatedAt": "2026-12-04T05:01:00Z",
  "error": {
    "code": "AGENT_FAILED",
    "message": "Не удалось получить ответ агента. Проверьте историю перед новой отправкой: часть действий могла выполниться.",
    "retryable": false,
    "details": []
  }
}
```

Пример `REQUEST_INTERRUPTED` после перезапуска сервера:

```json
{
  "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
  "sessionId": "7",
  "status": "failed",
  "userMessageId": "101",
  "assistantMessageId": null,
  "createdAt": "2026-12-04T05:00:00Z",
  "updatedAt": "2026-12-04T05:01:00Z",
  "error": {
    "code": "REQUEST_INTERRUPTED",
    "message": "Обработка запроса прервана после перезапуска сервера. Проверьте историю: часть действий могла выполниться.",
    "retryable": false,
    "details": []
  }
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный ID или UUID, непустое тело GET либо неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-chat-request) |
| 404 | `SESSION_NOT_FOUND` | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 404 | `REQUEST_NOT_FOUND` | В доступном диалоге нет запроса с этим `requestId`. | [JSON](#example-request-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-chat-request"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/sessions/7/requests/not-a-uuid
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "requestId",
        "message": "Ожидается UUID."
      }
    ]
  }
}
```

## История диалога

### GET /api/sessions/{sessionId}/messages

Возвращает последние элементы истории, более старые при прокрутке вверх или новые при опросе.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `sessionId` | Путь | ID | Да | ID диалога. |
| `beforeSequence` | Query | Строка | Нет | Положительный `int64`. Возвращаются ближайшие элементы строго до указанного номера. |
| `afterSequence` | Query | Строка | Нет | `"0"` или положительный `int64`. Возвращаются первые элементы строго после указанного номера. |
| `limit` | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |

Тело запроса отсутствует.

Курсоры `beforeSequence` и `afterSequence` нельзя передавать вместе. Без курсора сервер возвращает последние `limit` элементов. Во всех случаях `items` отсортирован по числовому `sequence` по возрастанию.

**Пример запроса**

```http
GET /api/sessions/7/messages
```

**Ответ**

`200 OK` · [`HistoryPage`](#historypage)

```json
{
  "items": [
    {
      "id": "101",
      "sequence": "1",
      "createdAt": "2026-12-04T05:00:00Z",
      "kind": "message",
      "role": "user",
      "content": "Какие источники подключены?",
      "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
      "toolCalls": [],
      "toolCallId": null,
      "digest": null
    },
    {
      "id": "102",
      "sequence": "2",
      "createdAt": "2026-12-04T05:00:04Z",
      "kind": "message",
      "role": "assistant",
      "content": "Подключены MCP релизов Aurora и MCP задач Aurora.",
      "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
      "toolCalls": [],
      "toolCallId": null,
      "digest": null
    }
  ],
  "nextAfterSequence": "2",
  "nextBeforeSequence": null,
  "hasMore": false,
  "latestRequest": {
    "requestId": "17453c74-1e77-4f88-8231-1d5bc8eebc92",
    "sessionId": "7",
    "status": "succeeded",
    "userMessageId": "101",
    "assistantMessageId": "102",
    "createdAt": "2026-12-04T05:00:00Z",
    "updatedAt": "2026-12-04T05:00:04Z",
    "error": null
  }
}
```

Например, на момент открытия в диалоге есть элементы с номерами от 1 до 100. После открытия появляются элементы 101 и 102.

| Запрос | Номера в `items` | `nextBeforeSequence` | `nextAfterSequence` | `hasMore` |
|---|---|---|---|---|
| `GET /api/sessions/7/messages` | 51–100 | `"51"` | `"100"` | `false` |
| `GET /api/sessions/7/messages?beforeSequence=51` | 1–50 | `null` | `null` | `false` |
| `GET /api/sessions/7/messages?afterSequence=100` | 101, 102 | `null` | `"102"` | `false` |

Пустая история нового диалога содержит `items: []`, `nextBeforeSequence: null`, `nextAfterSequence: "0"`, `hasMore: false` и `latestRequest: null`.

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный ID, `limit` вне диапазона, неверный формат курсора, оба курсора переданы вместе, непустое тело GET или неизвестный параметр. | [Запрос и ответ](#example-validation-get-history) |
| 400 | `INVALID_CURSOR` | `afterSequence` больше последнего опубликованного номера. | [Запрос и ответ](#example-invalid-after-sequence) |
| 404 | `SESSION_NOT_FOUND` | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-history"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/sessions/7/messages?afterSequence=-1&limit=50
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "afterSequence",
        "message": "Укажите 0 или положительный int64."
      }
    ]
  }
}
```

## Сводки

### POST /api/digests

Запускает генерацию разовой сводки из интерфейса без создания расписания.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `title` | JSON | Строка | Да | Непустое название после удаления пробелов по краям, до 255 символов. |
| `promptTemplate` | JSON | Строка | Да | Непустая инструкция генерации после удаления пробелов по краям. |
| `sourceIds` | JSON | Массив ID | Да | Хотя бы один ID подключённого источника пользователя. Порядок и повторы ID не имеют значения. |
| `from` | JSON | Момент времени | Нет | Начало периода включительно. Передаётся вместе с `until`. Явный `null` недопустим. |
| `until` | JSON | Момент времени | Нет | Конец периода исключительно, позже `from`. Явный `null` недопустим. |

Тело запроса передаётся в JSON.

**Пример запроса**

```http
POST /api/digests
Content-Type: application/json

{
  "title": "Релизы Aurora за день",
  "promptTemplate": "Собери изменения сроков релизов Aurora",
  "sourceIds": [
    "3",
    "5"
  ],
  "from": "2026-12-04T05:00:00Z",
  "until": "2026-12-05T05:00:00Z"
}
```

**Ответ**

`202 Accepted` · [`DigestRequest`](#digestrequest)

```json
{
  "requestId": "2a134bd1-9e90-4b59-b391-70cebc0acf3e",
  "status": "queued",
  "createdAt": "2026-12-05T05:02:50Z",
  "updatedAt": "2026-12-05T05:02:50Z",
  "digest": null,
  "error": null
}
```

Если обе границы периода пропущены, сервер фиксирует последние 24 часа на момент приёма. Отложенная обработка использует этот же период.

`202` подтверждает сохранение запроса до обращения к MCP и LLM. Бэкенд назначает запросу `requestId`, а фронтенд использует его из ответа для чтения состояния. Создание через интерфейс не добавляет сообщения в чат. Сводка имеет `scheduleId=null`.

При частичном сбое в тексте перечислены недоступные источники. Успешный опрос без обновлений сохраняется как сводка «Обновлений нет». Полный отказ источников или ошибка генерации дают `failed` с `DIGEST_GENERATION_FAILED`. Ошибка сохранения подготовленной сводки даёт `failed` с `DIGEST_SAVE_FAILED`. В обоих случаях выпуск не сохраняется, `digest=null`, `error.retryable=false`. [Q-10](../project/open-questions.md#q-10-полнота-и-период-информационной-сводки).

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный JSON или ID источника, пустое поле/массив, длинное название, неверные даты, одна граница периода или неизвестное поле/параметр. | [Запрос и ответ](#example-validation-post-digest) |
| 404 | `SOURCE_NOT_FOUND` | Один из источников отсутствует или принадлежит другому пользователю. | [JSON](#example-source-not-found) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Тело запроса не имеет типа `application/json`. | [JSON](#example-unsupported-media-type) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-post-digest"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
POST /api/digests
Content-Type: application/json

{
  "title": "Релизы Aurora за день",
  "promptTemplate": "Собери изменения сроков релизов Aurora",
  "sourceIds": ["3"],
  "from": "2026-12-05T05:00:00Z",
  "until": "2026-12-04T05:00:00Z"
}
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "until",
        "message": "Должно быть позже значения from."
      }
    ]
  }
}
```

### GET /api/digests/requests/{requestId}

Возвращает состояние генерации и сохранённую сводку после её завершения.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `requestId` | Путь | UUID | Да | ID запроса генерации. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests/requests/2a134bd1-9e90-4b59-b391-70cebc0acf3e
```

**Ответ**

`200 OK` · [`DigestRequest`](#digestrequest)

```json
{
  "requestId": "2a134bd1-9e90-4b59-b391-70cebc0acf3e",
  "status": "succeeded",
  "createdAt": "2026-12-05T05:02:50Z",
  "updatedAt": "2026-12-05T05:03:00Z",
  "digest": {
    "id": "43",
    "title": "Релизы Aurora за день",
    "createdAt": "2026-12-05T05:03:00Z",
    "timezone": "Europe/Samara",
    "scheduleId": null,
    "scheduleTitle": null,
    "path": "/digests/43",
    "content": "## Релизы Aurora\nПериод: 4 декабря, 09:00 – 5 декабря, 09:00 (Europe/Samara).\nИсточники: MCP релизов Aurora, MCP задач Aurora.\n\nРелиз перенесён на 6 декабря."
  },
  "error": null
}
```

Query-параметров нет. HTTP-статус остаётся `200 OK` для всех состояний обработки. Поле `digest` заполнено только при `succeeded`. Готовность поискового индекса не задерживает выдачу текста.

При ошибке генерации возвращается `200 OK` с `status: "failed"`. Коды обработки: `DIGEST_GENERATION_FAILED`, `DIGEST_SAVE_FAILED` или `REQUEST_INTERRUPTED`.

Пример `DIGEST_GENERATION_FAILED`:

```json
{
  "requestId": "2a134bd1-9e90-4b59-b391-70cebc0acf3e",
  "status": "failed",
  "createdAt": "2026-12-05T05:02:50Z",
  "updatedAt": "2026-12-05T05:03:00Z",
  "digest": null,
  "error": {
    "code": "DIGEST_GENERATION_FAILED",
    "message": "Не удалось получить данные выбранных источников.",
    "retryable": false,
    "details": []
  }
}
```

При ошибке сохранения уже подготовленного текста также возвращается `200 OK`. Неуспешная транзакция не оставляет выпуск, `digest=null`, `retryable=false`. Пока БД недоступна, чтение состояния отвечает `503 SERVICE_UNAVAILABLE`.

Пример `DIGEST_SAVE_FAILED`:

```json
{
  "requestId": "2a134bd1-9e90-4b59-b391-70cebc0acf3e",
  "status": "failed",
  "createdAt": "2026-12-05T05:02:50Z",
  "updatedAt": "2026-12-05T05:03:00Z",
  "digest": null,
  "error": {
    "code": "DIGEST_SAVE_FAILED",
    "message": "Не удалось сохранить подготовленную сводку.",
    "retryable": false,
    "details": []
  }
}
```

Пример `REQUEST_INTERRUPTED` после перезапуска сервера:

```json
{
  "requestId": "2a134bd1-9e90-4b59-b391-70cebc0acf3e",
  "status": "failed",
  "createdAt": "2026-12-05T05:02:50Z",
  "updatedAt": "2026-12-05T05:03:00Z",
  "digest": null,
  "error": {
    "code": "REQUEST_INTERRUPTED",
    "message": "Генерация прервана после перезапуска сервера.",
    "retryable": false,
    "details": []
  }
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный UUID, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digest-request) |
| 404 | `REQUEST_NOT_FOUND` | Запрос отсутствует или недоступен пользователю. | [JSON](#example-request-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-digest-request"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/digests/requests/not-a-uuid
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "requestId",
        "message": "Ожидается UUID."
      }
    ]
  }
}
```

### GET /api/digests

Возвращает сведения о сводках без полного текста. Порядок: `createdAt`, затем числовой `id`, оба по убыванию.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `limit` | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| `cursor` | Query | Строка | Нет | `nextCursor` предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests?limit=1
```

**Ответ**

`200 OK` · [`Page<DigestSummary>`](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "43",
      "title": "Релизы Aurora за день",
      "createdAt": "2026-12-05T05:03:00Z",
      "timezone": "Europe/Samara",
      "scheduleId": null,
      "scheduleTitle": null,
      "path": "/digests/43"
    }
  ],
  "nextCursor": "2026-12-05T05:03:00Z,43"
}
```

Каждый элемент `items` имеет формат `DigestSummary`. Полные тексты не загружаются вместе со списком. Для открытия выбранной сводки используется GET по её `id`. Список включает плановые и разовые сводки, в том числе ещё не проиндексированные. При отсутствии сводок возвращаются `items: []` и `nextCursor: null`.

Пустой список:

```json
{
  "items": [],
  "nextCursor": null
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `limit`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digests) |
| 400 | `INVALID_CURSOR` | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-digests"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/digests?limit=101
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "limit",
        "message": "Укажите целое число от 1 до 100."
      }
    ]
  }
}
```

### GET /api/digests/{digestId}

Возвращает полный текст выбранной сохранённой сводки.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `digestId` | Путь | ID | Да | ID сводки. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests/42
```

**Ответ**

`200 OK` · [`DigestDetail`](#digestdetail)

```json
{
  "id": "42",
  "title": "Утренние релизы Aurora",
  "createdAt": "2026-12-05T05:00:10Z",
  "timezone": "Europe/Samara",
  "scheduleId": "9",
  "scheduleTitle": "Утренние релизы Aurora",
  "path": "/digests/42",
  "content": "## Релизы Aurora\nПериод: 4 декабря, 09:00 – 5 декабря, 09:00 (Europe/Samara).\nИсточники: MCP релизов Aurora, MCP задач Aurora.\n\nРелиз перенесён на 6 декабря."
}
```

Query-параметров нет. `DigestDetail` содержит все поля `DigestSummary` и `content` с полным Markdown-текстом той же сводки. Период, использованные источники и сведения о частичном результате находятся в `content`. Фронтенд показывает их как часть текста.

У разового выпуска `scheduleId` и `scheduleTitle` равны `null`. Пустой сохранённый текст возвращается как `""`. Неготовый индекс не препятствует чтению. Чтение не создаёт выпуск и не вызывает LLM.

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `digestId`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digest) |
| 404 | `DIGEST_NOT_FOUND` | Сводка отсутствует или принадлежит другому пользователю. | [JSON](#example-digest-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-digest"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/digests/not-an-id
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "digestId",
        "message": "ID должен быть положительным целым числом."
      }
    ]
  }
}
```

## Расписания

`Schedule` описывает [подписку](../requirements/overview.md#словарь-данных) целиком: выбранные источники, инструкцию генерации и расписание запусков.

### POST /api/schedules

Создаёт активную подписку из интерфейса.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `title` | JSON | Строка | Да | Непустое название после удаления пробелов по краям, до 255 символов. |
| `cronExpression` | JSON | Строка | Да | Шесть полей Spring cron, до 100 символов после удаления пробелов. Должен существовать будущий запуск. |
| `promptTemplate` | JSON | Строка | Да | Непустая инструкция генерации после удаления пробелов по краям. |
| `sourceIds` | JSON | Массив ID | Да | Хотя бы один ID подключённого источника пользователя. Порядок и повторы ID не имеют значения. |

Тело запроса передаётся в JSON.

**Пример запроса**

```http
POST /api/schedules
Content-Type: application/json

{
  "title": "Утренние релизы Aurora",
  "cronExpression": "0 0 9 * * *",
  "promptTemplate": "Собери сводку по релизам Aurora за последние сутки",
  "sourceIds": [
    "3",
    "5"
  ]
}
```

**Ответ**

`201 Created` · [`Schedule`](#schedule)

```json
{
  "id": "10",
  "title": "Утренние релизы Aurora",
  "state": "active",
  "cronExpression": "0 0 9 * * *",
  "timezone": "Europe/Samara",
  "promptTemplate": "Собери сводку по релизам Aurora за последние сутки",
  "sources": [
    {
      "id": "3",
      "name": "MCP релизов Aurora",
      "status": "ACTIVE"
    },
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "status": "ACTIVE"
    }
  ],
  "lastRunAt": null,
  "nextRunAt": "2026-12-05T05:00:00Z",
  "lastError": null,
  "createdAt": "2026-12-04T06:00:00Z",
  "originSessionId": null
}
```

Сервер вычисляет `nextRunAt` в часовом поясе пользователя. Новая подписка имеет `state: "active"`, `lastRunAt: null`, `lastError: null`, `originSessionId: null`. Генерация не запускается при создании: первый выпуск готовится в `nextRunAt`. Выпуски подписки из интерфейса доступны на странице сводок и не доставляются в чат.

Пример `0 0 9 * * *` означает ежедневный запуск в 09:00. Таймзона и состояние не передаются клиентом при создании.

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный JSON или ID источника, пустое поле/массив, длинное название/cron, неверный cron, отсутствие будущего запуска или неизвестное поле/параметр. | [Запрос и ответ](#example-validation-post-schedule) |
| 404 | `SOURCE_NOT_FOUND` | Источник отсутствует или принадлежит другому пользователю. | [JSON](#example-source-not-found) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Тело запроса не имеет типа `application/json`. | [JSON](#example-unsupported-media-type) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-post-schedule"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
POST /api/schedules
Content-Type: application/json

{
  "title": "Утренние релизы Aurora",
  "cronExpression": "not-a-cron",
  "promptTemplate": "Собери сводку по релизам Aurora за последние сутки",
  "sourceIds": ["3", "5"]
}
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "cronExpression",
        "message": "Укажите корректное шестипольное выражение Spring cron."
      }
    ]
  }
}
```

### GET /api/schedules

Возвращает активные и приостановленные подписки в порядке убывания числового `id`.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `limit` | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| `cursor` | Query | Строка | Нет | `nextCursor` предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/schedules?limit=1
```

**Ответ**

`200 OK` · [`Page<Schedule>`](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "10",
      "title": "Утренние релизы Aurora",
      "state": "active",
      "cronExpression": "0 0 9 * * *",
      "timezone": "Europe/Samara",
      "promptTemplate": "Собери сводку по релизам Aurora за последние сутки",
      "sources": [
        {
          "id": "3",
          "name": "MCP релизов Aurora",
          "status": "ACTIVE"
        },
        {
          "id": "5",
          "name": "MCP задач Aurora",
          "status": "ACTIVE"
        }
      ],
      "lastRunAt": null,
      "nextRunAt": "2026-12-05T05:00:00Z",
      "lastError": null,
      "createdAt": "2026-12-04T06:00:00Z",
      "originSessionId": null
    }
  ],
  "nextCursor": "10"
}
```

`Schedule` описывает подписку целиком: название, источники, инструкцию генерации и расписание запусков. Удалённые подписки не входят в список. Если активных и приостановленных подписок нет, возвращаются `items: []` и `nextCursor: null`.

Ошибка планового запуска находится в `lastError` соответствующей подписки. При успешном чтении списка HTTP-статус остаётся `200 OK`, даже если в нём есть подписки с ошибками генерации.

Пустой список:

```json
{
  "items": [],
  "nextCursor": null
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `limit`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-schedules) |
| 400 | `INVALID_CURSOR` | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-schedules"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/schedules?limit=0
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "limit",
        "message": "Укажите целое число от 1 до 100."
      }
    ]
  }
}
```

### GET /api/schedules/{scheduleId}

Возвращает настройки, состояние и последнюю ошибку запуска одной подписки.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `scheduleId` | Путь | ID | Да | ID подписки. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/schedules/9
```

**Ответ**

`200 OK` · [`Schedule`](#schedule)

```json
{
  "id": "9",
  "title": "Утренние релизы Aurora",
  "state": "active",
  "cronExpression": "0 0 9 * * *",
  "timezone": "Europe/Samara",
  "promptTemplate": "Собери сводку по релизам Aurora за последние сутки",
  "sources": [
    {
      "id": "3",
      "name": "MCP релизов Aurora",
      "status": "ACTIVE"
    },
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "status": "ACTIVE"
    }
  ],
  "lastRunAt": "2026-12-05T05:00:00Z",
  "nextRunAt": "2026-12-07T05:00:00Z",
  "lastError": {
    "code": "DIGEST_GENERATION_FAILED",
    "message": "Не удалось получить данные источников.",
    "occurredAt": "2026-12-06T05:00:10Z"
  },
  "createdAt": "2026-12-04T05:10:00Z",
  "originSessionId": "7"
}
```

Query-параметров нет. При `paused` или `deleted` поле `nextRunAt` равно `null`. Удалённая подписка доступна владельцу по ID со значением `state: "deleted"`, хотя её нет в списке.

В примере показана ошибка последнего планового запуска. `lastError` не является ошибкой чтения API: ответ имеет статус `200 OK`. Возможные коды запуска: `DIGEST_GENERATION_FAILED` и `DIGEST_SAVE_FAILED`. Ошибка сбрасывается после следующего успешного запуска. Чтение подписки не запускает генерацию.

Пример `DIGEST_SAVE_FAILED` в поле `lastError`:

```json
{
  "code": "DIGEST_SAVE_FAILED",
  "message": "Не удалось сохранить подготовленную сводку.",
  "occurredAt": "2026-12-06T05:00:10Z"
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `scheduleId`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-schedule) |
| 404 | `SCHEDULE_NOT_FOUND` | Подписка отсутствует или принадлежит другому пользователю. | [JSON](#example-schedule-not-found) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-schedule"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/schedules/not-an-id
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "scheduleId",
        "message": "ID должен быть положительным целым числом."
      }
    ]
  }
}
```

## Источники для форм

### GET /api/sources

Возвращает подключённые MCP-источники для выбора при создании сводки или подписки.

**Параметры**

| Поле | Где | Тип | Обязательное | Правило |
|---|---|---|---|---|
| `limit` | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| `cursor` | Query | Строка | Нет | `nextCursor` предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sources?limit=2
```

**Ответ**

`200 OK` · [`Page<Source>`](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "status": "ACTIVE"
    },
    {
      "id": "3",
      "name": "MCP релизов Aurora",
      "status": "ACTIVE"
    }
  ],
  "nextCursor": null
}
```

Источники отсортированы по числовому `id` по убыванию. В список входят все состояния: `ACTIVE`, `UNAVAILABLE`, `ERROR`. Выбранные ID передаются в `sourceIds`. Статус может измениться между заполнением формы и генерацией.

Ответ содержит только `id`, `name`, `status`. Адреса, ключи доступа, заголовки авторизации и схемы инструментов не передаются. При отсутствии источников возвращаются `items: []` и `nextCursor: null`. Подключение нового источника выполняется через чат.

Пустой список:

```json
{
  "items": [],
  "nextCursor": null
}
```

**Ошибки**

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный `limit`, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-sources) |
| 400 | `INVALID_CURSOR` | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |
| 429 | `TOO_MANY_REQUESTS` | Превышена частота запросов. Заголовок `Retry-After` задаёт время до повтора в секундах. | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может принять запрос или прочитать данные. Ответ содержит `Retry-After`. | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка API. | [JSON](#example-internal-error) |

<a id="example-validation-get-sources"></a>
Пример запроса с ошибочными данными и ответ сервера:

```http
GET /api/sources?limit=101
```

`400 Bad Request`

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Запрос содержит некорректные данные.",
    "retryable": false,
    "details": [
      {
        "field": "limit",
        "message": "Укажите целое число от 1 до 100."
      }
    ]
  }
}
```

## Форматы ответов

### Session

| Поле | Тип | Значение |
|---|---|---|
| `id` | ID | Диалог текущего пользователя |
| `title` | Строка | Название пользователя или модели. Пока название не задано, `"Новый диалог"`. |
| `createdAt` | Момент времени | Создание диалога |
| `updatedAt` | Момент времени | Последнее изменение названия или добавление элемента истории |
| `timezone` | Часовой пояс | Текущий часовой пояс пользователя |
| `latestRequest` | `ChatRequest` или `null` | Последний принятый запрос диалога, включая его состояние. При отсутствии запросов `null`. |

### ChatRequest

| Поле | Тип | Значение |
|---|---|---|
| `requestId` | UUID | ID принятого запроса, назначенный бэкендом. |
| `sessionId` | ID | Диалог, которому принадлежит запрос. |
| `status` | Строка | Одно из состояний ниже. |
| `userMessageId` | ID | Сохранённое сообщение пользователя. |
| `assistantMessageId` | ID или `null` | Итоговое сообщение при `succeeded`. |
| `createdAt` | Момент времени | Приём запроса. |
| `updatedAt` | Момент времени | Последняя смена состояния. |
| `error` | Ошибка или `null` | Поля из раздела «Ошибки» без внешней обёртки. Только при `failed`. |

| Состояние | Значение | Следующее состояние |
|---|---|---|
| `queued` | Запрос принят и сохранён, обработка ещё не началась. | `running` или `failed` |
| `running` | Harness обрабатывает сообщение и может вызывать инструменты. | `succeeded` или `failed` |
| `succeeded` | Итоговое сообщение агента сохранено в истории. | Терминальное состояние |
| `failed` | Обработка завершилась с ошибкой или была прервана. | Терминальное состояние |

`userMessageId` заполнен у любого принятого запроса. `assistantMessageId` заполнен только при `succeeded`, `error` только при `failed`. В остальных случаях эти поля равны `null`. Запросы хранятся вместе с историей диалога.

Статус `succeeded` и итоговое сообщение становятся доступны одновременно. Ошибка LLM, таймаут или сбой обработки дают `failed` с кодом `AGENT_FAILED`. Сохранённые сообщения и результаты инструментов остаются в истории. GET запроса возвращает `200` независимо от статуса обработки.

После перезапуска обработка `queued` продолжается. Прежние `running` получают `failed` с кодом `REQUEST_INTERRUPTED` до приёма новых сообщений. Автоматического повторного выполнения нет. Ошибки обработки содержат `retryable: false` и предупреждение о возможных выполненных действиях. Для нового запуска пользователь отправляет новое сообщение.

### ChatItem

| Поле `ChatItem` | Тип | Значение |
|---|---|---|
| `id` | ID | Идентификатор элемента истории |
| `sequence` | Порядковый номер | Порядок публикации в диалоге, начиная с `"1"` |
| `createdAt` | Момент времени | Публикация элемента в истории |
| `kind` | `message`, `digest` или `digestUpdate` | Сообщение, плановый выпуск или служебное событие об изменении текста выпуска |
| `role` | `user`, `assistant` или `tool` | Для `digest` и `digestUpdate` всегда `assistant` |
| `content` | Строка или `null` | Текст сообщения, результат инструмента или полный текст выпуска. `null` разрешён у `assistant` с непустым `toolCalls` и у `digestUpdate`. |
| `requestId` | UUID или `null` | Запрос к агенту, породивший сообщение. Для планового выпуска, события `digestUpdate` и старых сообщений без связи возвращается `null`. |
| `toolCalls` | Массив `ToolCall` | Только у сообщения `assistant` с вызовами. В остальных случаях `[]`. |
| `toolCallId` | Строка или `null` | Идентификатор вызова у `role: "tool"`. В остальных случаях `null`. |
| `digest` | `DigestSummary` или `null` | Для `kind: "digest"` и `kind: "digestUpdate"` содержит сведения о соответствующем выпуске. В остальных случаях `null`. |

История содержит сообщения, сведения об инструментах, плановые выпуски и служебные события об изменении выпусков. `id` и `sequence` постоянны. История сохраняется после перезапуска и сжатия контекста LLM. Системные инструкции, внутреннее резюме и секреты не передаются.

Элемент `kind: "digestUpdate"` не отображается как сообщение и не передаётся в контекст LLM. Поле `digest` содержит `DigestSummary` изменённого выпуска, `content` равно `null`. Событие появляется, когда текст уже опубликованного выпуска изменился, и служит сигналом открытому чату. `id` и `sequence` самого выпуска не меняются.

Пример события:

```json
{
  "id": "105",
  "sequence": "5",
  "createdAt": "2026-12-05T07:30:00Z",
  "kind": "digestUpdate",
  "role": "assistant",
  "content": null,
  "requestId": null,
  "toolCalls": [],
  "toolCallId": null,
  "digest": {
    "id": "42",
    "title": "Утренние релизы Aurora",
    "createdAt": "2026-12-05T05:00:10Z",
    "timezone": "Europe/Samara",
    "scheduleId": "9",
    "scheduleTitle": "Утренние релизы Aurora",
    "path": "/digests/42"
  }
}
```

Прежние сообщения однократно получают номера по `createdAt`, затем по числовому `id`. Системные записи пропускаются. Последующие чтения не меняют номера.

### Вызовы инструментов

| Поле ToolCall | Тип |
|---|---|
| `id` | Строковый идентификатор провайдера |
| `name` | Строка, название инструмента |
| `arguments` | Объект JSON или строка |

Если аргументы модели являются корректным объектом JSON, `arguments` возвращается объектом. Повреждённый JSON и значения других JSON-типов возвращаются исходной строкой. Если исходных аргументов нет, возвращается пустая строка. Ошибка аргументов не мешает чтению истории.

Пример вызова с повреждёнными аргументами:

```json
{
  "id": "109",
  "sequence": "6",
  "createdAt": "2026-12-05T06:00:01Z",
  "kind": "message",
  "role": "assistant",
  "content": null,
  "requestId": "828574b8-8cbc-4cb9-ae58-d320cd786641",
  "toolCalls": [
    {
      "id": "call_history_1",
      "name": "search_digest_history",
      "arguments": "{\"query\":"
    }
  ],
  "toolCallId": null,
  "digest": null
}
```

<a id="example-chat-tool-error"></a>

**Пример ошибки инструмента**

Инструмент получил некорректный JSON. Следующая запись в истории относится к вызову `call_history_1`.

```json
{
  "id": "110",
  "sequence": "7",
  "createdAt": "2026-12-05T06:00:02Z",
  "kind": "message",
  "role": "tool",
  "content": "Не удалось выполнить поиск по сводкам. Аргументы вызова содержат некорректный JSON.",
  "requestId": "828574b8-8cbc-4cb9-ae58-d320cd786641",
  "toolCalls": [],
  "toolCallId": "call_history_1",
  "digest": null
}
```

После ошибки инструмента запрос к агенту может оставаться в статусе `running`.

Результат с ролью `tool` связан с вызовом через `toolCallId`. Аргументы и результат доступны для просмотра как JSON или текст. Секреты заменяются на `[скрыто]`. Если удалить секрет из фрагмента нельзя, скрывается весь фрагмент.

Результат передаётся сохранённым текстом, итоговый ответ агента отдельным сообщением. Успешное чтение истории не подтверждает успех инструмента. Вызов и результат могут попасть в разные порции. У старого результата может быть `toolCallId` без соответствующей записи вызова в истории.

#### Прерванное создание расписания

Harness сохраняет запись о вызове `create_schedule` перед его выполнением. Расписание и сообщение об успешном выполнении с ID расписания сохраняются в одной транзакции. Harness использует сохранённый результат и не добавляет второе сообщение. Финальный ответ агента формируется после фиксации транзакции.

| Момент сбоя | Данные после перезапуска |
|---|---|
| После сохранения вызова, до фиксации транзакции, если результата ещё нет | Расписание и подтверждение отсутствуют. |
| После фиксации транзакции | В истории есть подтверждение с ID созданного расписания, даже если запрос завершился с `REQUEST_INTERRUPTED` до финального ответа агента. |

Клиент ищет результат по `requestId` и `toolCallId`. Если запрос уже не последний в диалоге, клиент читает его состояние через `GET /api/sessions/{sessionId}/requests/{requestId}`. При `REQUEST_INTERRUPTED` клиент дочитывает историю до конца для проверки результата вызова. Автоматического повтора вызова нет.

### HistoryPage

| Поле | Тип | Значение |
|---|---|---|
| `items` | Массив `ChatItem` | Элементы порции. |
| `nextBeforeSequence` | Строка или `null` | Для открытия и `beforeSequence` равен первому номеру порции, если есть более старые элементы. Для пустой порции, начала истории и `afterSequence` равен `null`. |
| `nextAfterSequence` | Строка или `null` | Для открытия и `afterSequence` равен последнему номеру порции. Если порция пуста, при открытии возвращается `"0"`, а при опросе сохраняется переданный `afterSequence`. Для `beforeSequence` равен `null`. |
| `hasMore` | Логическое | `true`, если запрос с `afterSequence` вернул порцию, после которой на момент чтения есть ещё новые элементы. Иначе `false`. |
| `latestRequest` | `ChatRequest` или `null` | Последний запрос независимо от состава порции, включая пустую. |

История и `latestRequest` в одном ответе соответствуют одному состоянию диалога. Все типы элементов входят в одну последовательность в порядке завершения транзакций. После выдачи номера `N` ранее недоступный элемент с номером меньше или равным `N` появиться не может. Одновременные ответ агента и выпуск получают разные номера. Порядок определяется `sequence`, не временем `createdAt` и не ID записи.

`afterSequence` больше последнего опубликованного номера даёт `400 INVALID_CURSOR`. В пустой истории последний номер считается равным `"0"`.

### DigestRequest

| Поле | Тип | Значение |
|---|---|---|
| `requestId` | UUID | ID принятого запроса, назначенный бэкендом |
| `status` | `queued`, `running`, `succeeded`, `failed` | Ожидание, генерация, сохранённый выпуск или ошибка |
| `createdAt` | Момент времени | Приём запроса |
| `updatedAt` | Момент времени | Последнее изменение состояния |
| `digest` | `DigestDetail` или `null` | Сохранённый выпуск при `succeeded`. В остальных состояниях `null`. |
| `error` | Ошибка или `null` | При `failed` содержит поля из раздела «Ошибки». Иначе `null`. |

Переходы: `queued` → `running` → `succeeded` или `failed`. Из `queued` также возможен `failed`. Выпуск и `succeeded` сохраняются атомарно. Готовность поискового индекса не задерживает завершение генерации.

После перезапуска `queued` продолжаются, прежние `running` завершаются как `failed` с `REQUEST_INTERRUPTED`. Полный отказ источников или ошибка генерации даёт `failed` с `DIGEST_GENERATION_FAILED`. Если подготовленный текст не удалось сохранить, возвращается `failed` с `DIGEST_SAVE_FAILED`. При `failed` поле `digest=null`, `error.retryable=false`, сохранённого выпуска нет. Автоматического перезапуска генерации нет. Запросы сохраняются после перезапуска.

Фронтенд сохраняет `requestId` из ответа POST и использует его для опроса `GET /api/digests/requests/{requestId}` примерно раз в две секунды без перекрытия запросов. GET отвечает сразу и возвращает `200` при любом состоянии обработки. При `queued` и `running` форма показывает ожидание, при `succeeded` сводку из `digest`, при `failed` ошибку. Закрытие страницы не отменяет генерацию. После открытия опрос можно продолжить по сохранённому `requestId`. Сетевые ошибки обрабатываются как при [опросе истории](#опрос-истории).

Чужой или отсутствующий запрос даёт `404 REQUEST_NOT_FOUND`. Чтение состояния не запускает генерацию.

### DigestSummary

`GET /api/digests` возвращает список сводок в поле `items`. Каждый элемент имеет формат `DigestSummary`: сведения о сводке без её текста. Это позволяет загрузить список, не передавая полные тексты всех сводок.

| Поле | Тип | Значение |
|---|---|---|
| `id` | ID | Один и тот же ID в API сводок, истории чата и ссылке |
| `title` | Строка | Название выпуска |
| `createdAt` | Момент времени | Сохранение выпуска |
| `timezone` | Часовой пояс | Текущий часовой пояс пользователя |
| `scheduleId` | ID или `null` | Расписание планового выпуска. Для разовой сводки `null`. |
| `scheduleTitle` | Строка или `null` | Текущее название связанного расписания. Для разовой сводки `null`. |
| `path` | Строка | Относительная ссылка фронтенда `/digests/{id}` |

### DigestDetail

При открытии сводки фронтенд вызывает `GET /api/digests/{digestId}`. Ответ имеет формат `DigestDetail`: все поля `DigestSummary` и обязательное `content` с полным текстом той же сводки. Пустой текст возвращается как `""`. Чужая или отсутствующая сводка даёт `404 DIGEST_NOT_FOUND`.

Период, использованные источники и сведения о частичном результате входят в Markdown-текст `content`. Фронтенд показывает их как часть сводки. Отдельных полей для них нет.

`path` открывает страницу фронтенда `/digests/{id}`. Она показывает тот же выпуск, что API и история чата. `path` совпадает с `digestPath` [ответа поиска](embedding.md#ссылка-на-сводку-в-чате). Внутренний инструмент использует числовой `digestId`, внешний API строку. При наличии `digest.id` клиент использует это поле, а не извлекает ID из текста модели.

### Schedule

Список включает активные и приостановленные подписки текущего пользователя. Удалённые подписки в список не входят. `GET /api/schedules/{scheduleId}` позволяет владельцу прочитать удалённую подписку со значением `state="deleted"`. Список и отдельная запись возвращают одинаковый набор полей.

| Поле | Тип | Значение |
|---|---|---|
| `id` | ID | Расписание текущего пользователя |
| `title` | Строка | Название |
| `state` | `active`, `paused`, `deleted` | Состояние подписки. Планировщик запускает только `active`. |
| `cronExpression` | Строка | Шесть полей Spring cron: секунды, минуты, часы, день месяца, месяц, день недели |
| `timezone` | Часовой пояс | Эффективный пояс пользователя, в котором планировщик вычисляет cron |
| `promptTemplate` | Строка | Сохранённая инструкция генерации |
| `sources` | Массив `Source` | Привязанные MCP-источники, отсортированные по ID как целому числу. При отсутствии `[]`. |
| `lastRunAt` | Момент времени или `null` | Начало последнего успешно завершённого запуска. До первого успешного запуска `null`. |
| `nextRunAt` | Момент времени или `null` | Следующая плановая или повторная попытка. Для `paused` и `deleted` возвращается `null`. |
| `lastError` | `ScheduleError` или `null` | Последняя ошибка планового запуска. До первой ошибки и после успешного запуска `null`. |
| `createdAt` | Момент времени | Создание расписания |
| `originSessionId` | ID или `null` | Диалог создания. Для расписания из формы или прежнего расписания без связи `null`. |

`timezone` соответствует часовому поясу пользователя. Время следующего запуска вычисляет сервер. Cron использует шесть полей Spring, например `0 0 9 * * *` для ежедневного запуска в 09:00 по `timezone`. После завершения запроса к агенту открытая страница расписаний перечитывает данные.

Пауза меняет состояние на `paused`, возобновление на `active`, удаление на `deleted`. Удалённая подписка не возобновляется. Ранее сохранённые сводки и связь с подпиской остаются доступны. Это соответствует [UC-008](../requirements/functional-specification.md#uc-008) и [UC-009](../requirements/functional-specification.md#uc-009).

При переходе с текущего `is_active` прежние активные записи получают `active`, неактивные получают `paused`. Восстановить признак прежнего удаления по этому флагу нельзя. Новые удаления сохраняются отдельно как `deleted`.

### ScheduleError

| Поле | Тип | Значение |
|---|---|---|
| `code` | Строка | `DIGEST_GENERATION_FAILED` при полном отказе источников или ошибке LLM. `DIGEST_SAVE_FAILED` при ошибке сохранения. |
| `message` | Строка | Пояснение пользователю без внутренних данных провайдера |
| `occurredAt` | Момент времени | Время неудачной попытки |

При неудачном запуске сервер сохраняет `lastError`, не создаёт сводку и не меняет `lastRunAt`. Ошибка сохраняется после перезапуска и сбрасывается после следующего успешного запуска. Частичная сводка считается успешным результатом.

При открытой странице расписаний фронтенд обновляет отображаемые записи примерно раз в две секунды и показывает `lastError` рядом с подпиской. Для открытой подписки используется `GET /api/schedules/{scheduleId}`, список перечитывается с начала до последней показанной порции. Запросы опроса не перекрываются. Обрыв связи обрабатывается как при [опросе истории](#опрос-истории). Чтение ошибки не запускает повторную генерацию.

### Source

| Поле | Тип | Значение |
|---|---|---|
| `id` | ID | Подключённый MCP-источник. |
| `name` | Строка | Название для отображения в интерфейсе. |
| `status` | Строка | `ACTIVE`, `UNAVAILABLE` или `ERROR`. |

## Отправка POST

На одно действие пользователя фронтенд отправляет один POST. Пока запрос выполняется, повторное нажатие кнопки отправки недоступно.

Если ответ потерялся или истёк таймаут, фронтенд показывает «Не удалось подтвердить отправку» и обновляет данные через GET. Для сообщения он перечитывает историю диалога, для остальных операций обновляет соответствующий список. Если ответ на создание сводки потерян, статус её генерации недоступен без `requestId`. Готовый выпуск появится в списке, если генерация завершится успешно. Сам POST фронтенд не повторяет. Новая отправка требует действия пользователя.

## Опрос истории

1. При открытии диалога получить `Session` и историю без курсора. Показать последние элементы диалога.
2. При прокрутке к началу загруженной истории передать `nextBeforeSequence` как `beforeSequence`, если он задан. Добавить полученные элементы сверху и сохранить позицию прокрутки.
3. Примерно раз в две секунды передавать `nextAfterSequence` как `afterSequence`. Если `hasMore=true`, сразу запросить следующую порцию. Сервер отвечает сразу. Для одного диалога клиент применяет ответ текущего запроса истории перед отправкой следующего, включая чтение более старых порций.
4. Объединять элементы по `sequence` и сортировать по его числовому значению. После добавления порции обновлять только курсор её направления. При открытии сохранить оба курсора. Один `digest.id` показывать в диалоге один раз. Элементы `digestUpdate` не показывать как сообщения.
5. Продолжать опрос для доставки плановых выпусков. Состояние последнего запроса доступно в `latestRequest`.

При изменении текста опубликованного выпуска сервер в той же транзакции добавляет в историю служебный элемент `digestUpdate` с новым `sequence` и `digest` изменённого выпуска. Событие доставляется тем же опросом `afterSequence`, что и новые сообщения, и не меняет правила курсоров. При первичной загрузке история уже содержит актуальный текст выпуска, поэтому кнопка не нужна. Клиент обрабатывает события из новых порций `afterSequence` для уже загруженных выпусков. События из начальной и более старых порций учитываются в курсорах.

| Событие | Действие клиента |
|---|---|
| Сетевая ошибка | Сохранить историю и курсоры, показать потерю связи. Увеличивать интервал повторов опроса до 30 секунд. После успешного ответа вернуть обычный интервал. Для `429` и `503` учитывать `Retry-After`. |
| Переключение диалога | Остановить прежний опрос. Поздний ответ отнести к исходному `sessionId`. |
| Повторное открытие | Запросить последние элементы без курсора. |
| `digestUpdate` | Если выпуск с этим `digest.id` уже загружен в историю чата, показать у него кнопку «Сводка обновлена · Обновить». Нажатие перечитывает только этот выпуск через `GET /api/digests/{digestId}` и заменяет текст на месте, сохраняя позицию в истории. Пока запрос выполняется, повторное нажатие для этого выпуска недоступно. При успешном чтении кнопка исчезает, если за время запроса не пришло более новое событие для этого выпуска. При ошибке прежний текст и кнопка сохраняются. Если выпуск не загружен, событие не создаёт видимого элемента. |
| `INVALID_CURSOR` | Сбросить загруженную историю и оба курсора. Запросить последние элементы без курсора. |
| `SESSION_NOT_FOUND` | Прекратить опрос и показать недоступность диалога |

Курсоры хранятся отдельно для каждого диалога вместе с загруженной историей. Закрытие браузера и потеря связи не отменяют принятый запрос или расписание. Пропущенные результаты можно прочитать из истории. Интервал опроса задаёт частоту чтения. Ориентир по времени ответа описан в Q-11.

## Плановые сводки в чате

### Связь с диалогом

При создании расписания Harness передаёт серверные `sessionId` и `userId` в инструмент через `ToolContext`. `sessionId` не является аргументом модели и не определяется открытой вкладкой. Диалог, расписание и источники должны принадлежать одному пользователю. При чужом или отсутствующем диалоге расписание не создаётся.

`originSessionId` сохраняется вместе с расписанием и не меняется при редактировании, паузе или возобновлении. API переноса расписания в другой диалог нет.

У прежних расписаний и расписаний, созданных вне чата, `originSessionId=null`. Они продолжают работать, выпуски доступны через API сводок. Автоматическая привязка и перенос прошлых выпусков в чат не выполняются, включая редактирование через чат. Для доставки в выбранный диалог создаётся новое расписание.

### Доставка выпуска

Сводка и запись истории исходного диалога сохраняются атомарно. При откате не сохраняется ни одна из них. Для расписания без диалога сохраняется только выпуск. Уникальность пары «диалог, выпуск» действует для элементов `kind: "digest"`. Повторная доставка не создаёт дубль. Каждое последующее исправление текста добавляет отдельное событие `digestUpdate`.

`ChatItem.content` содержит полный текст выпуска, `ChatItem.digest` его `DigestSummary`:

```json
{
  "id": "104",
  "sequence": "4",
  "createdAt": "2026-12-05T05:00:10Z",
  "kind": "digest",
  "role": "assistant",
  "content": "## Релизы Aurora\nПериод: 4 декабря, 09:00 – 5 декабря, 09:00 (Europe/Samara).\nИсточники: MCP релизов Aurora, MCP задач Aurora.\n\nРелиз перенесён на 6 декабря.",
  "requestId": null,
  "toolCalls": [],
  "toolCallId": null,
  "digest": {
    "id": "42",
    "title": "Утренние релизы Aurora",
    "createdAt": "2026-12-05T05:00:10Z",
    "timezone": "Europe/Samara",
    "scheduleId": "9",
    "scheduleTitle": "Утренние релизы Aurora",
    "path": "/digests/42"
  }
}
```

История чата и `GET /api/digests/{digestId}` используют одну сохранённую сводку. Повторного создания или генерации текста при доставке нет. Если текст изменён внутренним сервисом, при чтении оба представления возвращают текущую версию. Готовность поискового индекса не влияет на доступность текста. При изменении текста сервер добавляет в историю `digestUpdate` в той же транзакции, что и сохранение новой версии.

Доставка обновляет `updatedAt` исходного диалога и сохраняется после перезапуска. Открытый браузер и новое сообщение пользователя не требуются. Ошибка чтения истории не запускает генерацию. Защита от повторной доставки действует для одного `digestId`. Совпадение ручного и планового запусков остаётся [открытым вопросом Q-08](../project/open-questions.md#q-08-пропущенные-и-одновременные-запуски).

Плановые элементы могут находиться между вызовом инструмента и результатом в истории. При подготовке контекста LLM элементы `kind: "digest"` и `kind: "digestUpdate"` исключаются, пары `toolCalls` и `toolCallId` сохраняются в рамках запроса. Доставка не вызывает Harness. Поиск прошлых выпусков выполняется инструментом Embedding.

## Пагинация списков

Диалоги, сводки, расписания и источники возвращаются в `Page<T>`:

```json
{
  "items": [],
  "nextCursor": null
}
```

| Поле | Тип | Значение |
|---|---|---|
| `items` | Массив `T` | Элементы текущей порции. |
| `nextCursor` | Строка или `null` | Граница следующей порции по значениям сортировки последней возвращённой записи. Для последней или пустой порции `null`. |

Первая порция запрашивается без `cursor`. Для следующей порции фронтенд вызывает ту же ручку и передаёт `nextCursor` как `cursor`. Лимит можно менять от 1 до 100. По умолчанию возвращается до 50 записей.

| Список | Порядок | Формат курсора |
|---|---|---|
| Диалоги, расписания и источники | Числовой `id` по убыванию | ID, например `"7"` |
| Сводки | `createdAt`, затем числовой `id`, оба по убыванию | Дата создания в формате API и ID через запятую, например `"2026-12-05T05:03:00Z,43"` |

Сервер выбирает записи строго после указанной границы. Для списков по ID это записи с меньшим ID. Для сводок это записи с более ранним `createdAt` либо с тем же `createdAt` и меньшим ID. Изменение `updatedAt` или состояния расписания не меняет порядок. Каждая порция отражает данные на момент запроса, общий снимок на весь обход не фиксируется. Для новых записей список перечитывается с начала. Опрос истории использует отдельный `afterSequence`.

Неверный формат курсора даёт `400 INVALID_CURSOR`. Неверный `limit` даёт `400 VALIDATION_ERROR`.

## Ошибки

| Поле error | Значение |
|---|---|
| `code` | Постоянный машинный код |
| `message` | Краткое сообщение об ошибке для пользователя |
| `retryable` | При `true` операция может пройти после устранения временной причины. Фронтенд автоматически повторяет только чтение по правилам опроса. |
| `details` | Массив уточнений: `field` указывает поле или параметр, `message` объясняет конкретную причину. При отсутствии уточнений `[]`. |

`ChatRequest.error` и `DigestRequest.error` используют те же поля без внешней обёртки. Стек, SQL, секреты и тела ошибок провайдера не передаются. Клиент обрабатывает код и состояние, не текст сообщения.

| HTTP | `code` | Условие | `retryable` | Пример |
|---|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Неверный JSON, тип, ID, UUID, обязательное поле, параметр или `limit` | `false` | [POST /api/sessions](#example-validation-post-sessions) |
| 400 | `INVALID_CURSOR` | Неверный формат курсора списка или номер истории больше опубликованного | `false` | [Курсор списка](#example-invalid-cursor), [номер истории](#example-invalid-after-sequence) |
| 404 | `SESSION_NOT_FOUND` | Диалог отсутствует или принадлежит другому пользователю | `false` | [JSON](#example-session-not-found) |
| 404 | `REQUEST_NOT_FOUND` | Запрос к агенту или запрос генерации сводки отсутствует либо недоступен пользователю | `false` | [JSON](#example-request-not-found) |
| 404 | `DIGEST_NOT_FOUND` | Выпуск отсутствует или принадлежит другому пользователю | `false` | [JSON](#example-digest-not-found) |
| 404 | `SCHEDULE_NOT_FOUND` | Расписание отсутствует или принадлежит другому пользователю | `false` | [JSON](#example-schedule-not-found) |
| 404 | `SOURCE_NOT_FOUND` | Источник из `sourceIds` отсутствует или принадлежит другому пользователю | `false` | [JSON](#example-source-not-found) |
| 409 | `REQUEST_IN_PROGRESS` | В диалоге уже есть другой принятый запрос `queued` или `running` | `true` | [JSON](#example-request-in-progress) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Тело POST не имеет типа `application/json` | `false` | [JSON](#example-unsupported-media-type) |
| 429 | `TOO_MANY_REQUESTS` | Сервер временно ограничил частоту обращений | `true` | [JSON](#example-too-many-requests) |
| 503 | `SERVICE_UNAVAILABLE` | Сервер временно не может прочитать данные или принять работу | `true` | [JSON](#example-service-unavailable) |
| 500 | `INTERNAL_ERROR` | Непредусмотренная ошибка самого API | `false` | [JSON](#example-internal-error) |

Сначала проверяются тип содержимого, JSON и поля запроса (`415` или `400`), затем доступ к объектам (`404`). Поэтому неверное тело запроса к чужому диалогу даёт `400`. `SESSION_NOT_FOUND` возвращается до поиска вложенного запроса или истории. `429` и `503` содержат `Retry-After` в целых секундах.

Ошибки обработки `AGENT_FAILED`, `DIGEST_GENERATION_FAILED`, `DIGEST_SAVE_FAILED` и `REQUEST_INTERRUPTED` возвращаются внутри `ChatRequest` или `DigestRequest` с `retryable=false`. GET состояния отвечает `200 OK`.

Плановые ошибки `DIGEST_GENERATION_FAILED` и `DIGEST_SAVE_FAILED` входят в `lastError` типа [`ScheduleError`](#scheduleerror).

### Примеры HTTP-ошибок

Ссылка `JSON` ведёт к телу ответа. Таблицы ошибок ручек ведут к конкретным запросам и ответам для `400 VALIDATION_ERROR` и `400 INVALID_CURSOR`. Для `429` и `503` сервер также передаёт заголовок `Retry-After`.

<a id="example-invalid-cursor"></a>
#### 400 INVALID_CURSOR: курсор списка

Списки диалогов, сводок, расписаний и источников возвращают такой ответ при неверном формате `cursor`. В примере используется список диалогов.

```http
GET /api/sessions?cursor=invalid
```

`400 Bad Request`

```json
{
  "error": {
    "code": "INVALID_CURSOR",
    "message": "Не удалось загрузить следующую страницу списка.",
    "retryable": false,
    "details": [
      {
        "field": "cursor",
        "message": "Курсор недействителен. Запросите первую страницу без курсора."
      }
    ]
  }
}
```

<a id="example-invalid-after-sequence"></a>
#### 400 INVALID_CURSOR: номер истории

Предполагается, что последний опубликованный номер в диалоге меньше 999.

```http
GET /api/sessions/7/messages?afterSequence=999&limit=50
```

`400 Bad Request`

```json
{
  "error": {
    "code": "INVALID_CURSOR",
    "message": "Не удалось продолжить чтение истории.",
    "retryable": false,
    "details": [
      {
        "field": "afterSequence",
        "message": "Укажите номер не больше последнего опубликованного."
      }
    ]
  }
}
```

<a id="example-session-not-found"></a>
#### 404 SESSION_NOT_FOUND

```json
{
  "error": {
    "code": "SESSION_NOT_FOUND",
    "message": "Диалог не найден.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-request-in-progress"></a>
#### 409 REQUEST_IN_PROGRESS

```json
{
  "error": {
    "code": "REQUEST_IN_PROGRESS",
    "message": "В диалоге уже обрабатывается другое сообщение.",
    "retryable": true,
    "details": []
  }
}
```

<a id="example-request-not-found"></a>
#### 404 REQUEST_NOT_FOUND

```json
{
  "error": {
    "code": "REQUEST_NOT_FOUND",
    "message": "Запрос не найден.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-source-not-found"></a>
#### 404 SOURCE_NOT_FOUND

```json
{
  "error": {
    "code": "SOURCE_NOT_FOUND",
    "message": "Один из выбранных источников не найден.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-digest-not-found"></a>
#### 404 DIGEST_NOT_FOUND

```json
{
  "error": {
    "code": "DIGEST_NOT_FOUND",
    "message": "Сводка не найдена.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-schedule-not-found"></a>
#### 404 SCHEDULE_NOT_FOUND

```json
{
  "error": {
    "code": "SCHEDULE_NOT_FOUND",
    "message": "Подписка не найдена.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-unsupported-media-type"></a>
#### 415 UNSUPPORTED_MEDIA_TYPE

```json
{
  "error": {
    "code": "UNSUPPORTED_MEDIA_TYPE",
    "message": "Используйте Content-Type: application/json.",
    "retryable": false,
    "details": []
  }
}
```

<a id="example-too-many-requests"></a>
#### 429 TOO_MANY_REQUESTS

```json
{
  "error": {
    "code": "TOO_MANY_REQUESTS",
    "message": "Превышена частота запросов.",
    "retryable": true,
    "details": []
  }
}
```

<a id="example-service-unavailable"></a>
#### 503 SERVICE_UNAVAILABLE

```json
{
  "error": {
    "code": "SERVICE_UNAVAILABLE",
    "message": "Сервис временно недоступен.",
    "retryable": true,
    "details": []
  }
}
```

<a id="example-internal-error"></a>
#### 500 INTERNAL_ERROR

```json
{
  "error": {
    "code": "INTERNAL_ERROR",
    "message": "Внутренняя ошибка сервера.",
    "retryable": false,
    "details": []
  }
}
```
