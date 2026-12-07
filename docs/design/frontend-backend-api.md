# HTTP API

Целевой контракт HTTP API чата, сводок и расписаний. [Задача № 89](https://github.com/TLab-26/DigestAgent/issues/89).

## Общие правила

1. Базовый путь API - /api.
2. По решению заказчика в MVP авторизация отсутствует ([Q-13](../project/open-questions.md#q-13)).
3. Имена полей используют camelCase.
4. Ответы агента и сводки содержат Markdown.

| Значение | Формат |
|---|---|
| ID записи | Строка с положительным int64, например "42" |
| requestId | UUID запроса к агенту или на генерацию сводки, назначенный сервером |
| sequence | Строка с положительным int64. Номер элемента в диалоге, начиная с "1". |
| Дата и время | ISO 8601, UTC, суффикс Z. Доли секунды допустимы. |
| Часовой пояс | Идентификатор IANA, например Europe/Samara |
| Пустой массив | [] |
| Отсутствующее значение | null, если для поля не указано исключение |

## Операции

| Операция | Метод и URL | HTTP-статус | Тело ответа |
|---|---|---|---|
| [Создание диалога](#post-apisessions) | POST /api/sessions | 201 Created | Session |
| [Список диалогов](#get-apisessions) | GET /api/sessions | 200 OK | Page&lt;Session&gt; |
| [Диалог](#get-apisessionssessionid) | GET /api/sessions/{sessionId} | 200 OK | Session |
| [Отправка сообщения](#post-apisessionssessionidrequests) | POST /api/sessions/{sessionId}/requests | 202 Accepted | ChatRequest |
| [Состояние запроса](#get-apisessionssessionidrequestsrequestid) | GET /api/sessions/{sessionId}/requests/{requestId} | 200 OK | ChatRequest |
| [История диалога](#get-apisessionssessionidmessages) | GET /api/sessions/{sessionId}/messages | 200 OK | HistoryPage |
| [Создание разовой сводки](#post-apidigests) | POST /api/digests | 202 Accepted | DigestRequest |
| [Состояние генерации](#get-apidigestsrequestsrequestid) | GET /api/digests/requests/{requestId} | 200 OK | DigestRequest |
| [Список сводок](#get-apidigests) | GET /api/digests | 200 OK | Page&lt;DigestSummary&gt; |
| [Сводка](#get-apidigestsdigestid) | GET /api/digests/{digestId} | 200 OK | DigestDetail |
| [Создание расписания](#post-apischedules) | POST /api/schedules | 201 Created | Schedule |
| [Список расписаний](#get-apischedules) | GET /api/schedules | 200 OK | Page&lt;Schedule&gt; |
| [Расписание](#get-apischedulesscheduleid) | GET /api/schedules/{scheduleId} | 200 OK | Schedule |
| [Источники](#get-apisources) | GET /api/sources | 200 OK | Page&lt;Source&gt; |

## Диалоги

### POST /api/sessions

Создаёт пустой диалог.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| title | JSON | Строка или null | Нет | До 255 символов после удаления пробелов по краям. Пустое значение, null и отсутствие поля равнозначны. |

**Пример запроса**

```http
POST /api/sessions
Content-Type: application/json

{
  "title": "Релизы Aurora"
}
```

**Ответ**

201 Created · [Session](#session)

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

Каждый успешный POST возвращает новый диалог с назначенным сервером id.

Если title не задан, начальное название равно "Новый диалог". При первом успешном ответе оно заменяется автоматически сформированным названием (здесь нужно будет завести задачу на формирование названия нейронкой как в кодексе и тд) длиной до 255 символов. При ошибке формирования остаётся "Новый диалог". Название, переданное при создании, сохраняется.

Если модель сформировала название диалога, оно возвращается в поле title ответа GET /api/sessions/{sessionId}. К моменту первого успешного ответа агента, когда статус запроса принимает значение succeeded, эта ручка уже возвращает сформированное название.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный JSON, тип поля, название длиннее 255 символов, неизвестное поле или query-параметр. | [Запрос и ответ](#example-validation-post-sessions) |
| 415 | UNSUPPORTED_MEDIA_TYPE | У тела запроса тип содержимого, отличный от application/json. | [JSON](#example-unsupported-media-type) |

<a id="example-validation-post-sessions"></a>
**Пример ошибки валидации**

```http
POST /api/sessions
Content-Type: application/json

{
  "title": 42
}
```

400 Bad Request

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

Возвращает диалоги в порядке убывания числового id.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| limit | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| cursor | Query | Строка | Нет | nextCursor предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions?limit=1
```

**Ответ**

200 OK · [Page&lt;Session&gt;](#пагинация-списков)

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

В списке четыре диалога с ID 9, 7, 4 и 2.

1. GET /api/sessions?limit=2 возвращает диалоги 9, 7 и nextCursor: "7".
2. GET /api/sessions?limit=2&amp;cursor=7 возвращает диалоги 4, 2 и nextCursor: null.

latestRequest содержит последний принятый запрос или null, если запросов ещё не было.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный limit, тип параметра, непустое тело GET или неизвестный параметр. | [Запрос и ответ](#example-validation-get-sessions) |
| 400 | INVALID_CURSOR | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |

<a id="example-validation-get-sessions"></a>
**Пример ошибки валидации**

```http
GET /api/sessions?limit=0
```

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| sessionId | Путь | ID | Да | ID диалога. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions/7
```

**Ответ**

200 OK · [Session](#session)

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

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный формат sessionId, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-session) |
| 404 | SESSION_NOT_FOUND | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |

<a id="example-validation-get-session"></a>
**Пример ошибки валидации**

```http
GET /api/sessions/not-an-id
```

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| sessionId | Путь | ID | Да | ID диалога. |
| content | JSON | Строка | Да | Непустая после удаления пробелов по краям. Отдельного предела числа символов нет. |

**Пример запроса**

```http
POST /api/sessions/7/requests
Content-Type: application/json

{
  "content": "Какие источники подключены?"
}
```

**Ответ**

202 Accepted · [ChatRequest](#chatrequest)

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

202 Accepted содержит идентификаторы принятого запроса и сохранённого сообщения пользователя. Состояние доступно через GET /api/sessions/{sessionId}/requests/{requestId}.

При наличии запроса в состоянии queued или running новый POST в этот диалог возвращает 409 REQUEST_IN_PROGRESS.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный JSON или ID диалога, пустой content, неверный тип или неизвестное поле либо параметр. | [Запрос и ответ](#example-validation-post-chat-request) |
| 404 | SESSION_NOT_FOUND | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 409 | REQUEST_IN_PROGRESS | В диалоге есть другой принятый запрос queued или running. Новое сообщение не сохраняется. | [JSON](#example-request-in-progress) |
| 415 | UNSUPPORTED_MEDIA_TYPE | Тело запроса не имеет типа application/json. | [JSON](#example-unsupported-media-type) |

<a id="example-validation-post-chat-request"></a>
**Пример ошибки валидации**

```http
POST /api/sessions/7/requests
Content-Type: application/json

{
  "content": "   "
}
```

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| sessionId | Путь | ID | Да | ID диалога. |
| requestId | Путь | UUID | Да | ID запроса к агенту. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sessions/7/requests/17453c74-1e77-4f88-8231-1d5bc8eebc92
```

**Ответ**

200 OK · [ChatRequest](#chatrequest)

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

HTTP-статус для всех состояний запроса, включая failed, равен 200 OK.

Ошибки обработки передаются в error с кодом AGENT_FAILED или REQUEST_INTERRUPTED.

<a id="example-chat-llm-failed"></a>

**Пример сбоя LLM**

После отправки сообщения модель не ответила. Запрос состояния GET /api/sessions/7/requests/17453c74-1e77-4f88-8231-1d5bc8eebc92 возвращает 200 OK с таким телом.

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

Пример REQUEST_INTERRUPTED после перезапуска сервера:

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

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный ID или UUID, непустое тело GET либо неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-chat-request) |
| 404 | SESSION_NOT_FOUND | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |
| 404 | REQUEST_NOT_FOUND | В доступном диалоге нет запроса с этим requestId. | [JSON](#example-request-not-found) |

<a id="example-validation-get-chat-request"></a>
**Пример ошибки валидации**

```http
GET /api/sessions/7/requests/not-a-uuid
```

400 Bad Request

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

Возвращает элементы истории с пагинацией по sequence.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| sessionId | Путь | ID | Да | ID диалога. |
| beforeSequence | Query | Строка | Нет | Положительный int64. Возвращаются ближайшие элементы строго до указанного номера. |
| afterSequence | Query | Строка | Нет | "0" или положительный int64. Возвращаются первые элементы строго после указанного номера. |
| limit | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |

Тело запроса отсутствует.

Курсоры beforeSequence и afterSequence нельзя передавать вместе. Без курсора сервер возвращает последние limit элементов. Во всех случаях items отсортирован по числовому sequence по возрастанию.

**Пример запроса**

```http
GET /api/sessions/7/messages
```

**Ответ**

200 OK · [HistoryPage](#historypage)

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

| Запрос | Номера в items | nextBeforeSequence | nextAfterSequence | hasMore |
|---|---|---|---|---|
| GET /api/sessions/7/messages | 51–100 | "51" | "100" | false |
| GET /api/sessions/7/messages?beforeSequence=51 | 1–50 | null | null | false |
| GET /api/sessions/7/messages?afterSequence=100 | 101, 102 | null | "102" | false |

Пустая история нового диалога содержит items: [], nextBeforeSequence: null, nextAfterSequence: "0", hasMore: false и latestRequest: null.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный ID, limit вне диапазона, неверный формат курсора, оба курсора переданы вместе, непустое тело GET или неизвестный параметр. | [Запрос и ответ](#example-validation-get-history) |
| 400 | INVALID_CURSOR | afterSequence больше последнего опубликованного номера. | [Запрос и ответ](#example-invalid-after-sequence) |
| 404 | SESSION_NOT_FOUND | Диалог отсутствует или принадлежит другому пользователю. | [JSON](#example-session-not-found) |

<a id="example-validation-get-history"></a>
**Пример ошибки валидации**

```http
GET /api/sessions/7/messages?afterSequence=-1&limit=50
```

400 Bad Request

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

Создаёт запрос на генерацию разовой сводки без расписания.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| title | JSON | Строка | Да | Непустое название после удаления пробелов по краям, до 255 символов. |
| promptTemplate | JSON | Строка | Да | Непустая инструкция генерации после удаления пробелов по краям. Отдельного предела числа символов нет. |
| sourceIds | JSON | Массив ID | Да | Хотя бы один ID подключённого источника пользователя. Порядок и повторы ID не имеют значения. |
| from | JSON | Момент времени | Нет | Начало периода включительно. Передаётся вместе с until. Явный null недопустим. |
| until | JSON | Момент времени | Нет | Конец периода исключительно, позже from. Явный null недопустим. |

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

202 Accepted · [DigestRequest](#digestrequest)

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

Если границы периода не заданы, период равен последним 24 часам на момент приёма запроса.

202 Accepted содержит назначенный сервером requestId. Состояние доступно через GET /api/digests/requests/{requestId}. У разовой сводки scheduleId=null.

Частичный результат содержит перечень недоступных источников в content. При отсутствии обновлений текст содержит «Обновлений нет». При полном отказе источников или ошибке генерации возвращается DIGEST_GENERATION_FAILED, при ошибке сохранения DIGEST_SAVE_FAILED. В обоих случаях status="failed", digest=null, error.retryable=false.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный JSON или ID источника, пустое поле/массив, длинное название, неверные даты, одна граница периода или неизвестное поле/параметр. | [Запрос и ответ](#example-validation-post-digest) |
| 404 | SOURCE_NOT_FOUND | Один из источников отсутствует или принадлежит другому пользователю. | [JSON](#example-source-not-found) |
| 415 | UNSUPPORTED_MEDIA_TYPE | Тело запроса не имеет типа application/json. | [JSON](#example-unsupported-media-type) |

<a id="example-validation-post-digest"></a>
**Пример ошибки валидации**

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

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| requestId | Путь | UUID | Да | ID запроса генерации. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests/requests/2a134bd1-9e90-4b59-b391-70cebc0acf3e
```

**Ответ**

200 OK · [DigestRequest](#digestrequest)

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
    "content": "## Релизы Aurora\nПериод: 4 декабря, 09:00 – 5 декабря, 09:00 (Europe/Samara).\nИсточники: MCP релизов Aurora, MCP задач Aurora.\n\nРелиз перенесён на 6 декабря."
  },
  "error": null
}
```

HTTP-статус для всех состояний равен 200 OK. Поле digest заполнено только при succeeded.

При ошибке генерации возвращается 200 OK с status: "failed". Коды обработки: DIGEST_GENERATION_FAILED, DIGEST_SAVE_FAILED или REQUEST_INTERRUPTED.

Пример DIGEST_GENERATION_FAILED:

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

При DIGEST_SAVE_FAILED возвращаются status="failed", digest=null и error.retryable=false. При недоступности API состояния возвращается 503 SERVICE_UNAVAILABLE.

Пример DIGEST_SAVE_FAILED:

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

Пример REQUEST_INTERRUPTED после перезапуска сервера:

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

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный UUID, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digest-request) |
| 404 | REQUEST_NOT_FOUND | Запрос отсутствует или недоступен пользователю. | [JSON](#example-request-not-found) |

<a id="example-validation-get-digest-request"></a>
**Пример ошибки валидации**

```http
GET /api/digests/requests/not-a-uuid
```

400 Bad Request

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

Возвращает сведения о сводках без полного текста в порядке убывания числового id.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| limit | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| cursor | Query | Строка | Нет | nextCursor предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests?limit=1
```

**Ответ**

200 OK · [Page&lt;DigestSummary&gt;](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "43",
      "title": "Релизы Aurora за день",
      "createdAt": "2026-12-05T05:03:00Z",
      "timezone": "Europe/Samara",
      "scheduleId": null,
      "scheduleTitle": null
    }
  ],
  "nextCursor": "43"
}
```

Список содержит плановые и разовые сводки. Для пустого списка items=[], nextCursor=null.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный limit, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digests) |
| 400 | INVALID_CURSOR | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |

<a id="example-validation-get-digests"></a>
**Пример ошибки валидации**

```http
GET /api/digests?limit=101
```

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| digestId | Путь | ID | Да | ID сводки. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/digests/42
```

**Ответ**

200 OK · [DigestDetail](#digestdetail)

```json
{
  "id": "42",
  "title": "Утренние релизы Aurora",
  "createdAt": "2026-12-05T05:00:10Z",
  "timezone": "Europe/Samara",
  "scheduleId": "9",
  "scheduleTitle": "Утренние релизы Aurora",
  "content": "## Релизы Aurora\nПериод: 4 декабря, 09:00 – 5 декабря, 09:00 (Europe/Samara).\nИсточники: MCP релизов Aurora, MCP задач Aurora.\n\nРелиз перенесён на 6 декабря."
}
```

DigestDetail содержит все поля DigestSummary и content с полным Markdown-текстом. Период, источники и сведения о частичном результате входят в content.

У разового выпуска scheduleId и scheduleTitle равны null. Пустой текст возвращается как "".

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный digestId, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-digest) |
| 404 | DIGEST_NOT_FOUND | Сводка отсутствует или принадлежит другому пользователю. | [JSON](#example-digest-not-found) |

<a id="example-validation-get-digest"></a>
**Пример ошибки валидации**

```http
GET /api/digests/not-an-id
```

400 Bad Request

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

Schedule описывает [подписку](../requirements/overview.md#словарь-данных) целиком: выбранные источники, инструкцию генерации и расписание запусков.

### POST /api/schedules

Создаёт активную подписку.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| title | JSON | Строка | Да | Непустое название после удаления пробелов по краям, до 255 символов. |
| cronExpression | JSON | Строка | Да | Шесть полей Spring cron, до 100 символов после удаления пробелов по краям. Должен существовать будущий запуск. |
| promptTemplate | JSON | Строка | Да | Непустая инструкция генерации после удаления пробелов по краям. Отдельного предела числа символов нет. |
| sourceIds | JSON | Массив ID | Да | Хотя бы один ID подключённого источника пользователя. Порядок и повторы ID не имеют значения. |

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

201 Created · [Schedule](#schedule)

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
      "url": "https://releases.aurora.example/mcp",
      "status": "ACTIVE"
    },
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "url": "https://tasks.aurora.example/mcp",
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

Новая подписка имеет state="active", lastRunAt=null, lastError=null, originSessionId=null. nextRunAt содержит время первого запуска в UTC. Часовой пояс расписания указан в timezone.

Пример 0 0 9 \* \* \* означает ежедневный запуск в 09:00. Таймзона и состояние не передаются клиентом при создании.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный JSON или ID источника, пустое поле/массив, длинное название/cron, неверный cron, отсутствие будущего запуска или неизвестное поле/параметр. | [Запрос и ответ](#example-validation-post-schedule) |
| 404 | SOURCE_NOT_FOUND | Источник отсутствует или принадлежит другому пользователю. | [JSON](#example-source-not-found) |
| 415 | UNSUPPORTED_MEDIA_TYPE | Тело запроса не имеет типа application/json. | [JSON](#example-unsupported-media-type) |

<a id="example-validation-post-schedule"></a>
**Пример ошибки валидации**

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

400 Bad Request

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

Возвращает активные и приостановленные подписки в порядке убывания числового id.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| limit | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| cursor | Query | Строка | Нет | nextCursor предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/schedules?limit=1
```

**Ответ**

200 OK · [Page&lt;Schedule&gt;](#пагинация-списков)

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
          "url": "https://releases.aurora.example/mcp",
          "status": "ACTIVE"
        },
        {
          "id": "5",
          "name": "MCP задач Aurora",
          "url": "https://tasks.aurora.example/mcp",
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

Schedule описывает подписку целиком: название, источники, инструкцию генерации и расписание запусков. Удалённые подписки не входят в список. Если активных и приостановленных подписок нет, возвращаются items: [] и nextCursor: null.

Ошибка планового запуска находится в lastError соответствующей подписки. При успешном чтении списка HTTP-статус остаётся 200 OK, даже если в нём есть подписки с ошибками генерации.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный limit, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-schedules) |
| 400 | INVALID_CURSOR | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |

<a id="example-validation-get-schedules"></a>
**Пример ошибки валидации**

```http
GET /api/schedules?limit=0
```

400 Bad Request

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

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| scheduleId | Путь | ID | Да | ID подписки. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/schedules/9
```

**Ответ**

200 OK · [Schedule](#schedule)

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
      "url": "https://releases.aurora.example/mcp",
      "status": "ACTIVE"
    },
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "url": "https://tasks.aurora.example/mcp",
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

Query-параметров нет. При paused или deleted поле nextRunAt равно null. Удалённая подписка доступна владельцу по ID со значением state: "deleted", хотя её нет в списке.

lastError содержит ошибку последнего запуска с кодом DIGEST_GENERATION_FAILED или DIGEST_SAVE_FAILED. Ответ чтения подписки имеет статус 200 OK.

Пример DIGEST_SAVE_FAILED в поле lastError:

```json
{
  "code": "DIGEST_SAVE_FAILED",
  "message": "Не удалось сохранить подготовленную сводку.",
  "occurredAt": "2026-12-06T05:00:10Z"
}
```

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный scheduleId, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-schedule) |
| 404 | SCHEDULE_NOT_FOUND | Подписка отсутствует или принадлежит другому пользователю. | [JSON](#example-schedule-not-found) |

<a id="example-validation-get-schedule"></a>
**Пример ошибки валидации**

```http
GET /api/schedules/not-an-id
```

400 Bad Request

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

## Источники

### GET /api/sources

Возвращает подключённые MCP-источники для выбора при создании сводки или подписки.

**Параметры**

| Поле | Где | Тип | Обязательное | Описание |
|---|---|---|---|---|
| limit | Query | Целое число | Нет | От 1 до 100. По умолчанию 50. |
| cursor | Query | Строка | Нет | nextCursor предыдущей порции. Для первой порции не передаётся. |

Тело запроса отсутствует.

**Пример запроса**

```http
GET /api/sources?limit=2
```

**Ответ**

200 OK · [Page&lt;Source&gt;](#пагинация-списков)

```json
{
  "items": [
    {
      "id": "5",
      "name": "MCP задач Aurora",
      "url": "https://tasks.aurora.example/mcp",
      "status": "ACTIVE"
    },
    {
      "id": "3",
      "name": "MCP релизов Aurora",
      "url": "https://releases.aurora.example/mcp",
      "status": "ACTIVE"
    }
  ],
  "nextCursor": null
}
```

Источники отсортированы по числовому id по убыванию. Допустимые состояния ACTIVE, UNAVAILABLE, ERROR.

Ответ содержит id, name, url, status. Для пустого списка items=[], nextCursor=null.

**Ошибки**

Также применяются [общие HTTP-ошибки](#ошибки).

| HTTP | Код | Условие | Пример |
|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный limit, непустое тело GET или неизвестный query-параметр. | [Запрос и ответ](#example-validation-get-sources) |
| 400 | INVALID_CURSOR | Неверный формат курсора. | [Запрос и ответ](#example-invalid-cursor) |

<a id="example-validation-get-sources"></a>
**Пример ошибки валидации**

```http
GET /api/sources?limit=101
```

400 Bad Request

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
| id | ID | Диалог текущего пользователя |
| title | Строка | Название пользователя или модели. Пока название не задано, "Новый диалог". |
| createdAt | Момент времени | Создание диалога |
| updatedAt | Момент времени | Последнее изменение названия или добавление элемента истории |
| timezone | Часовой пояс | Текущий часовой пояс пользователя |
| latestRequest | ChatRequest или null | Последний принятый запрос диалога, включая его состояние. При отсутствии запросов null. |

### ChatRequest

| Поле | Тип | Значение |
|---|---|---|
| requestId | UUID | ID принятого запроса, назначенный сервером. |
| sessionId | ID | Диалог, которому принадлежит запрос. |
| status | Строка | Одно из состояний ниже. |
| userMessageId | ID | Сохранённое сообщение пользователя. Заполнено у любого принятого запроса. |
| assistantMessageId | ID или null | ID итогового сообщения при succeeded. В остальных состояниях null. |
| createdAt | Момент времени | Приём запроса. |
| updatedAt | Момент времени | Последняя смена состояния. |
| error | Ошибка или null | Поля из раздела «Ошибки» без внешней обёртки. Только при failed. |

| Состояние | Значение | Следующее состояние |
|---|---|---|
| queued | Запрос принят и сохранён, обработка ещё не началась. | running или failed |
| running | Запрос обрабатывается. | succeeded или failed |
| succeeded | Итоговое сообщение агента сохранено в истории. | Терминальное состояние |
| failed | Обработка завершилась с ошибкой или была прервана. | Терминальное состояние |

Статус succeeded и итоговое сообщение становятся доступны одновременно. Ошибка LLM, таймаут или сбой обработки дают failed с кодом AGENT_FAILED.

REQUEST_INTERRUPTED означает прерывание обработки при перезапуске сервера. При failed ранее опубликованные сообщения и результаты инструментов доступны в истории.

### ChatItem

| Поле ChatItem | Тип | Значение |
|---|---|---|
| id | ID | Идентификатор элемента истории |
| sequence | Порядковый номер | Порядок публикации в диалоге, начиная с "1" |
| createdAt | Момент времени | Публикация элемента в истории |
| kind | message, digest или digestUpdate | Сообщение, плановый выпуск или служебное событие об изменении текста выпуска |
| role | user, assistant или tool | Для digest и digestUpdate всегда assistant |
| content | Строка или null | Текст сообщения, результат инструмента или полный текст выпуска. null разрешён у assistant с непустым toolCalls и у digestUpdate. |
| requestId | UUID или null | Запрос к агенту, породивший сообщение. Для планового выпуска, события digestUpdate и старых сообщений без связи возвращается null. |
| toolCalls | Массив ToolCall | Только у сообщения assistant с вызовами. В остальных случаях []. |
| toolCallId | Строка или null | Идентификатор вызова у role: "tool". В остальных случаях null. |
| digest | DigestSummary или null | Для kind: "digest" и kind: "digestUpdate" содержит сведения о соответствующем выпуске. В остальных случаях null. |

id и sequence элемента постоянны.

kind="digestUpdate" сообщает об изменении опубликованной сводки. Поле digest содержит её DigestSummary, content=null. id и sequence исходного элемента digest сохраняются. Его content содержит текущий текст сводки, совпадающий с GET /api/digests/{digestId}.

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
    "scheduleTitle": "Утренние релизы Aurora"
  }
}
```

**Пример плановой сводки в истории**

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
    "scheduleTitle": "Утренние релизы Aurora"
  }
}
```

### ToolCall

| Поле ToolCall | Тип |
|---|---|
| id | Строковый идентификатор провайдера |
| name | Строка, название инструмента |
| arguments | Объект JSON или строка |

Если аргументы модели являются корректным объектом JSON, arguments возвращается объектом. Повреждённый JSON и значения других JSON-типов возвращаются исходной строкой. Если исходных аргументов нет, возвращается пустая строка. Ошибка аргументов не мешает чтению истории.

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

Инструмент получил некорректный JSON. Следующая запись в истории относится к вызову call_history_1.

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

После ошибки инструмента запрос к агенту может оставаться в статусе running.

Секреты в аргументах и результатах заменены на [скрыто].

Вызов инструмента и его результат могут попасть в разные порции истории. У старого результата может быть toolCallId без соответствующей записи вызова.

### HistoryPage

| Поле | Тип | Значение |
|---|---|---|
| items | Массив ChatItem | Элементы порции. |
| nextBeforeSequence | Строка или null | Без курсора и при beforeSequence равен первому номеру порции, если есть более старые элементы. Для пустой порции, начала истории и afterSequence равен null. |
| nextAfterSequence | Строка или null | Без курсора и при afterSequence равен последнему номеру порции. Если порция пуста, без курсора возвращается "0", а при afterSequence сохраняется переданный afterSequence. Для beforeSequence равен null. |
| hasMore | Логическое | true, если запрос с afterSequence вернул порцию, после которой на момент чтения есть ещё новые элементы. Иначе false. |
| latestRequest | ChatRequest или null | Последний запрос независимо от состава порции, включая пустую. |

История и latestRequest отражают одно состояние диалога. sequence задаёт общий порядок всех типов элементов. Новые элементы имеют номера больше ранее опубликованных.

afterSequence больше последнего опубликованного номера даёт 400 INVALID_CURSOR. В пустой истории последний номер считается равным "0".

### DigestRequest

| Поле | Тип | Значение |
|---|---|---|
| requestId | UUID | ID принятого запроса, назначенный сервером |
| status | queued, running, succeeded, failed | Ожидание, генерация, сохранённый выпуск или ошибка |
| createdAt | Момент времени | Приём запроса |
| updatedAt | Момент времени | Последнее изменение состояния |
| digest | DigestDetail или null | Сохранённый выпуск при succeeded. В остальных состояниях null. |
| error | Ошибка или null | При failed содержит поля из раздела «Ошибки». Иначе null. |

Допустимые переходы состояний совпадают с ChatRequest.

При failed поле error содержит DIGEST_GENERATION_FAILED, DIGEST_SAVE_FAILED или REQUEST_INTERRUPTED с retryable=false.

### DigestSummary

Сведения о сводке в списках и истории.

| Поле | Тип | Значение |
|---|---|---|
| id | ID | Один и тот же ID в API сводок, истории чата и ссылке |
| title | Строка | Название выпуска |
| createdAt | Момент времени | Сохранение выпуска |
| timezone | Часовой пояс | Текущий часовой пояс пользователя |
| scheduleId | ID или null | Расписание планового выпуска. Для разовой сводки null. |
| scheduleTitle | Строка или null | Текущее название связанного расписания. Для разовой сводки null. |

### DigestDetail

Все поля DigestSummary и обязательное поле content типа строка с полным Markdown-текстом. Пустой текст равен "".

### Schedule

| Поле | Тип | Значение |
|---|---|---|
| id | ID | Расписание текущего пользователя |
| title | Строка | Название |
| state | active, paused, deleted | Состояние подписки. |
| cronExpression | Строка | Шесть полей Spring cron: секунды, минуты, часы, день месяца, месяц, день недели |
| timezone | Часовой пояс | Часовой пояс расписания |
| promptTemplate | Строка | Сохранённая инструкция генерации |
| sources | Массив Source | Привязанные MCP-источники, отсортированные по ID как целому числу. При отсутствии []. |
| lastRunAt | Момент времени или null | Начало последнего успешно завершённого запуска. До первого успешного запуска null. |
| nextRunAt | Момент времени или null | Следующая плановая или повторная попытка. Для paused и deleted возвращается null. |
| lastError | ScheduleError или null | Последняя ошибка планового запуска. До первой ошибки и после успешного запуска null. |
| createdAt | Момент времени | Создание расписания |
| originSessionId | ID или null | Диалог создания. Постоянное значение. Для расписания без связи с диалогом null. |

### ScheduleError

| Поле | Тип | Значение |
|---|---|---|
| code | Строка | DIGEST_GENERATION_FAILED при полном отказе источников или ошибке LLM. DIGEST_SAVE_FAILED при ошибке сохранения. |
| message | Строка | Пояснение пользователю без внутренних данных провайдера |
| occurredAt | Момент времени | Время неудачной попытки |

При ошибке запуска lastError содержит причину сбоя, lastRunAt сохраняет значение последнего успешного запуска. После успешного запуска lastError=null.

### Source

| Поле | Тип | Значение |
|---|---|---|
| id | ID | Подключённый MCP-источник. |
| name | Строка | Название источника. |
| url | Строка | URL подключения к MCP-серверу. |
| status | Строка | ACTIVE, UNAVAILABLE или ERROR. |

## Пагинация списков

Диалоги, сводки, расписания и источники возвращаются в Page&lt;T&gt;:

```json
{
  "items": [],
  "nextCursor": null
}
```

| Поле | Тип | Значение |
|---|---|---|
| items | Массив T | Элементы текущей порции. |
| nextCursor | Строка или null | ID последней записи в текущей порции, передаваемый как cursor для получения следующей порции. Для последней или пустой порции null. |

Первая порция запрашивается без cursor. Следующая порция запрашивается с cursor, равным полученному nextCursor. limit от 1 до 100, по умолчанию 50.

Все списки отсортированы по числовому id по убыванию. Курсор содержит ID, например "43". Следующая порция содержит записи с id меньше cursor. Каждая порция отражает данные на момент запроса.

Неверный формат курсора даёт 400 INVALID_CURSOR. Неверный limit даёт 400 VALIDATION_ERROR.

## Ошибки

| Поле error | Значение |
|---|---|
| code | Постоянный машинный код |
| message | Краткое сообщение об ошибке для пользователя |
| retryable | При true ошибка вызвана временной причиной. |
| details | Массив уточнений: field указывает поле или параметр, message объясняет конкретную причину. При отсутствии уточнений []. |

ChatRequest.error и DigestRequest.error используют те же поля без внешней обёртки. Стек, SQL, секреты и тела ошибок провайдера не передаются.

| HTTP | code | Условие | retryable | Пример |
|---|---|---|---|---|
| 400 | VALIDATION_ERROR | Неверный JSON, тип, ID, UUID, обязательное поле, параметр или limit | false | [POST /api/sessions](#example-validation-post-sessions) |
| 400 | INVALID_CURSOR | Неверный формат курсора списка или номер истории больше опубликованного | false | [Курсор списка](#example-invalid-cursor), [номер истории](#example-invalid-after-sequence) |
| 404 | SESSION_NOT_FOUND | Диалог отсутствует или принадлежит другому пользователю | false | [JSON](#example-session-not-found) |
| 404 | REQUEST_NOT_FOUND | Запрос к агенту или запрос генерации сводки отсутствует либо недоступен пользователю | false | [JSON](#example-request-not-found) |
| 404 | DIGEST_NOT_FOUND | Выпуск отсутствует или принадлежит другому пользователю | false | [JSON](#example-digest-not-found) |
| 404 | SCHEDULE_NOT_FOUND | Расписание отсутствует или принадлежит другому пользователю | false | [JSON](#example-schedule-not-found) |
| 404 | SOURCE_NOT_FOUND | Источник из sourceIds отсутствует или принадлежит другому пользователю | false | [JSON](#example-source-not-found) |
| 409 | REQUEST_IN_PROGRESS | В диалоге уже есть другой принятый запрос queued или running | true | [JSON](#example-request-in-progress) |
| 415 | UNSUPPORTED_MEDIA_TYPE | Тело POST не имеет типа application/json | false | [JSON](#example-unsupported-media-type) |
| 429 | TOO_MANY_REQUESTS | Сервер временно ограничил частоту обращений | true | [JSON](#example-too-many-requests) |
| 503 | SERVICE_UNAVAILABLE | Сервер временно не может прочитать данные или принять работу | true | [JSON](#example-service-unavailable) |
| 500 | INTERNAL_ERROR | Непредусмотренная ошибка самого API | false | [JSON](#example-internal-error) |

Сначала проверяются тип содержимого, JSON и поля запроса (415 или 400), затем доступ к объектам (404). Поэтому неверное тело запроса к чужому диалогу даёт 400. SESSION_NOT_FOUND возвращается до поиска вложенного запроса или истории. 429 и 503 содержат Retry-After в целых секундах.

Ошибки обработки AGENT_FAILED, DIGEST_GENERATION_FAILED, DIGEST_SAVE_FAILED и REQUEST_INTERRUPTED возвращаются внутри ChatRequest или DigestRequest с retryable=false. GET состояния отвечает 200 OK.

Плановые ошибки DIGEST_GENERATION_FAILED и DIGEST_SAVE_FAILED входят в lastError типа [ScheduleError](#scheduleerror).

Общие для всех методов ошибки HTTP: 429 TOO_MANY_REQUESTS, 503 SERVICE_UNAVAILABLE, 500 INTERNAL_ERROR. Примеры приведены ниже.

### Примеры HTTP-ошибок

<a id="example-invalid-cursor"></a>
#### 400 INVALID_CURSOR: курсор списка

Списки диалогов, сводок, расписаний и источников возвращают такой ответ при неверном формате cursor. В примере используется список диалогов.

```http
GET /api/sessions?cursor=invalid
```

400 Bad Request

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

400 Bad Request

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

```http
GET /api/sessions/999
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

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

```http
POST /api/sessions/7/requests
Content-Type: application/json

{"content":"Какие источники подключены?"}
```

```http
HTTP/1.1 409 Conflict
Content-Type: application/json
```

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

```http
GET /api/sessions/7/requests/00000000-0000-4000-8000-000000000000
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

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

```http
POST /api/digests
Content-Type: application/json

{"title":"Релизы Aurora","promptTemplate":"Релизы Aurora","sourceIds":["999"]}
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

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

```http
GET /api/digests/999
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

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

```http
GET /api/schedules/999
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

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

```http
POST /api/sessions
Content-Type: text/plain

Новый диалог
```

```http
HTTP/1.1 415 Unsupported Media Type
Content-Type: application/json
```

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

```http
GET /api/sessions
```

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 30
Content-Type: application/json
```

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

```http
GET /api/sessions
```

```http
HTTP/1.1 503 Service Unavailable
Retry-After: 30
Content-Type: application/json
```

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

```http
GET /api/sessions
```

```http
HTTP/1.1 500 Internal Server Error
Content-Type: application/json
```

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
