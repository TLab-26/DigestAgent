# Консольный чат

Диаграмма показывает один ход диалога в текущей реализации DigestAgent. `ChatService` сохраняет сообщение пользователя, Harness вызывает модель через OpenRouter, а консоль выводит сохранённый ответ. [Код ChatService](../../src/main/java/com/digest/agent/service/ChatService.java), [код Harness](../../src/main/java/com/digest/agent/harness/AgentHarnessService.java).

<img src="../attachments/diagrams/console-chat-sequence.svg" alt="Один ход консольного чата DigestAgent с загрузкой истории, вызовом модели и сохранением ответа" width="1000">
