# Схема базы данных

[Схема в dbdiagram.io](https://dbdiagram.io/d/DigestAgent-6ad8e43bf65bbc60f6f427e3)

<img src="../attachments/diagrams/database-schema.svg" alt="Схема базы данных" width="1000">

## Перечисления

<table style="width: 100%; table-layout: fixed;">
<colgroup>
  <col width="22%">
  <col width="20%">
  <col width="58%">
</colgroup>
<thead>
  <tr><th>Тип</th><th>Значение</th><th>Описание</th></tr>
</thead>
<tbody>
  <tr>
    <th rowspan="3" valign="top" nowrap>mcp_status</th>
    <td valign="top"><strong>ACTIVE</strong></td>
    <td>Источник работает.</td>
  </tr>
  <tr>
    <td valign="top"><strong>UNAVAILABLE</strong></td>
    <td>Источник недоступен из-за таймаута или ошибки сети.</td>
  </tr>
  <tr>
    <td valign="top"><strong>ERROR</strong></td>
    <td>Ошибка авторизации или протокола.</td>
  </tr>
  <tr>
    <th rowspan="4" valign="top" nowrap>message_role</th>
    <td valign="top"><strong>user</strong></td>
    <td>Сообщение пользователя.</td>
  </tr>
  <tr>
    <td valign="top"><strong>assistant</strong></td>
    <td>Сообщение агента.</td>
  </tr>
  <tr>
    <td valign="top"><strong>tool</strong></td>
    <td>Результат вызова инструмента.</td>
  </tr>
  <tr>
    <td valign="top"><strong>system</strong></td>
    <td>Системная инструкция для модели.</td>
  </tr>
</tbody>
</table>
