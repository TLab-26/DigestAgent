# Пользовательские истории и критерии приёмки

<table style="width: 100%; table-layout: fixed;">
<colgroup>
  <col width="8%">
  <col width="10%">
  <col width="18%">
  <col width="64%">
</colgroup>
<thead>
  <tr><th>Эпик</th><th>US</th><th>Поле</th><th>Описание</th></tr>
</thead>
<tbody>
  <tr>
    <th rowspan="17" valign="top" nowrap><strong>E1</strong></th>
    <th colspan="3" align="left"><strong>Диалог с Агентом</strong></th>
  </tr>
  <tr>
    <th id="us-01" rowspan="6" valign="top" nowrap>US-01</th>
    <th colspan="2" align="left"><strong>Управлять сводками через диалог</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу общаться с Агентом на естественном языке, чтобы подключать источники и настраивать подписки.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-01.01</strong></td>
    <td>Агент отвечает на сообщение пользователя на русском языке не позднее чем через 30 секунд.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-01.02</strong></td>
    <td>После обращения Агента к источнику пользователь может просмотреть сведения о вызванном инструменте.</td>
  </tr>
  <tr>
    <th id="us-02" rowspan="5" valign="top" nowrap>US-02</th>
    <th colspan="2" align="left"><strong>Уточнять неоднозначные запросы</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу, чтобы Агент уточнял неоднозначные запросы, чтобы результат соответствовал моему намерению.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-02.01</strong></td>
    <td>При неоднозначном запросе Агент задаёт уточняющий вопрос. До уточнения подписка не создаётся.</td>
  </tr>
  <tr>
    <th id="us-03" rowspan="5" valign="top" nowrap>US-03</th>
    <th colspan="2" align="left"><strong>Просматривать историю диалога</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу видеть историю диалога после перезагрузки страницы, чтобы не терять контекст общения с Агентом.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-03.01</strong></td>
    <td>После повторного открытия чата сохранённые сообщения пользователя и Агента отображаются в исходном порядке.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="23" valign="top" nowrap><strong>E2</strong></th>
    <th colspan="3" align="left"><strong>Источники</strong></th>
  </tr>
  <tr>
    <th id="us-04" rowspan="6" valign="top" nowrap>US-04</th>
    <th colspan="2" align="left"><strong>Подключать источник через диалог</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу передать Агенту адрес MCP-источника в чате, чтобы использовать информацию этого источника в сводках.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-04.01</strong></td>
    <td>Перед добавлением источника Агент получает список его инструментов и по их описаниям проверяет поддержку поиска информации и получения обновлений.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-04.02</strong></td>
    <td>Недоступный источник не добавляется. Агент сообщает пользователю причину ошибки.</td>
  </tr>
  <tr>
    <th id="us-05" rowspan="5" valign="top" nowrap>US-05</th>
    <th colspan="2" align="left"><strong>Просматривать источники и их состояния</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу видеть список источников и их состояния, чтобы понимать, откуда Агент получает информацию.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-05.01</strong></td>
    <td>В списке отображаются все источники Агента пользователя и их состояния.</td>
  </tr>
  <tr>
    <th id="us-06" rowspan="6" valign="top" nowrap>US-06</th>
    <th colspan="2" align="left"><strong>Отключать источник</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу отключить источник, чтобы Агент больше не использовал его при подготовке новых сводок.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-06.01</strong></td>
    <td>Перед отключением источника пользователь видит список подписок, которые будут приостановлены, и запрос подтверждения.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-06.02</strong></td>
    <td>После подтверждения источник отключён от Агента пользователя, новые обращения к нему прекращены, затронутые подписки приостановлены.</td>
  </tr>
  <tr>
    <th id="us-07" rowspan="5" valign="top" nowrap>US-07</th>
    <th colspan="2" align="left"><strong>Подключать источник без перезапуска</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу подключать источник без перезапуска сервиса, чтобы сразу использовать его при подготовке сводок.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-07.01</strong></td>
    <td>Новый источник подключается без перезапуска сервиса и доступен для выбора в подписках пользователя.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="37" valign="top" nowrap><strong>E3</strong></th>
    <th colspan="3" align="left"><strong>Управление подписками</strong></th>
  </tr>
  <tr>
    <th id="us-08" rowspan="6" valign="top" nowrap>US-08</th>
    <th colspan="2" align="left"><strong>Создавать подписку через диалог</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу описать желаемую сводку одной фразой, чтобы Агент сам сформировал расписание и шаблон промпта.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-08.01</strong></td>
    <td>По описанию пользователя Агент формирует расписание и шаблон промпта. Пользователь видит выбранные источники, расписание и шаблон промпта.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-08.02</strong></td>
    <td>После подтверждения пользователя активная подписка сохраняется и отображается в списке подписок.</td>
  </tr>
  <tr>
    <th id="us-09" rowspan="5" valign="top" nowrap>US-09</th>
    <th colspan="2" align="left"><strong>Изменять подписку через диалог</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу изменять подписку на естественном языке, чтобы корректировать подготовку сводок без создания новой подписки.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-09.01</strong></td>
    <td>После подтверждения изменения новое расписание сохраняется в существующей подписке. Новая подписка не создаётся.</td>
  </tr>
  <tr>
    <th id="us-10" rowspan="5" valign="top" nowrap>US-10</th>
    <th colspan="2" align="left"><strong>Приостанавливать подписку</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу приостанавливать подписку через диалог с Агентом, чтобы временно прекращать подготовку информационных сводок по её расписанию.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-10.01</strong></td>
    <td>После подтверждения приостановки подписка получает состояние «Приостановлена». Новые запуски по её расписанию не начинаются.</td>
  </tr>
  <tr>
    <th id="us-11" rowspan="5" valign="top" nowrap>US-11</th>
    <th colspan="2" align="left"><strong>Возобновлять подписку</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу возобновлять подписку через диалог с Агентом, чтобы снова получать информационные сводки по её расписанию.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-11.01</strong></td>
    <td>После подтверждения возобновления подписка получает состояние «Активна». Запуски по её расписанию возобновлены.</td>
  </tr>
  <tr>
    <th id="us-12" rowspan="5" valign="top" nowrap>US-12</th>
    <th colspan="2" align="left"><strong>Удалять подписку</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу удалять подписку через диалог с Агентом, чтобы отказаться от дальнейшего получения информационных сводок по ней.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-12.01</strong></td>
    <td>После подтверждения удаления подписка помечается удалённой, новые запуски прекращаются. Ранее сохранённые информационные сводки доступны в истории.</td>
  </tr>
  <tr>
    <th id="us-13" rowspan="5" valign="top" nowrap>US-13</th>
    <th colspan="2" align="left"><strong>Получать список подписок</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу просматривать список подписок через интерфейс или запрашивать его у Агента в чате, чтобы понимать, какие информационные сводки у меня настроены.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-13.01</strong></td>
    <td>Пользователь получает список подписок с их источниками, расписаниями и состояниями через интерфейс или по запросу Агенту в чате.</td>
  </tr>
  <tr>
    <th id="us-14" rowspan="5" valign="top" nowrap>US-14</th>
    <th colspan="2" align="left"><strong>Подготавливать сводку по запросу</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу запустить подготовку сводки по запросу, чтобы получить информацию до следующего планового запуска.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-14.01</strong></td>
    <td>По запросу пользователя Агент подготавливает информационную сводку по существующей подписке без ожидания планового времени. Состояние и расписание подписки сохраняются.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="12" valign="top" nowrap><strong>E4</strong></th>
    <th colspan="3" align="left"><strong>Исполнение расписаний</strong></th>
  </tr>
  <tr>
    <th id="us-15" rowspan="6" valign="top" nowrap>US-15</th>
    <th colspan="2" align="left"><strong>Получать сводки после перезапуска сервиса</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу получать сводки по расписанию после перезапуска сервиса, чтобы перезапуск не нарушал регулярное получение информации.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-15.01</strong></td>
    <td>После перезапуска сервиса активная подписка продолжает выполняться по сохранённому расписанию.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-15.02</strong></td>
    <td>Пользователю не нужно создавать подписку повторно после перезапуска сервиса.</td>
  </tr>
  <tr>
    <th id="us-16" rowspan="5" valign="top" nowrap>US-16</th>
    <th colspan="2" align="left"><strong>Получать частичную сводку при сбое источника</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу получать сводку при сбое одного источника, чтобы сохранять доступ к информации из остальных источников.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-16.01</strong></td>
    <td>При ошибке части источников информационная сводка формируется по полученным сведениям. В ней указаны недоступные источники и неполнота информации.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="23" valign="top" nowrap><strong>E5</strong></th>
    <th colspan="3" align="left"><strong>Информационные сводки</strong></th>
  </tr>
  <tr>
    <th id="us-17" rowspan="5" valign="top" nowrap>US-17</th>
    <th colspan="2" align="left"><strong>Получать структурированную сводку со ссылками</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу получать структурированную сводку со ссылками у каждого пункта, чтобы быстро находить важную информацию и проверять исходные материалы.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-17.01</strong></td>
    <td>Информационная сводка содержит заголовок и период. Пункты сгруппированы по источникам или приоритету. У каждого пункта указаны суть, источник, ссылка и дата.</td>
  </tr>
  <tr>
    <th id="us-18" rowspan="6" valign="top" nowrap>US-18</th>
    <th colspan="2" align="left"><strong>Просматривать историю сводок</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу видеть историю сводок и открывать выбранную сводку, чтобы возвращаться к ранее полученной информации.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-18.01</strong></td>
    <td>В истории отображаются сохранённые информационные сводки с датами и подписками.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-18.02</strong></td>
    <td>При выборе информационной сводки отображается её сохранённый текст.</td>
  </tr>
  <tr>
    <th id="us-19" rowspan="5" valign="top" nowrap>US-19</th>
    <th colspan="2" align="left"><strong>Исключать повторную информацию</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу получать сводки без повторения уже показанных сведений, чтобы сосредоточиться на изменениях.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-19.01</strong></td>
    <td>Сведения, которые уже включены в прежние сводки той же подписки и с тех пор не изменились, не повторяются в новой сводке.</td>
  </tr>
  <tr>
    <th id="us-20" rowspan="6" valign="top" nowrap>US-20</th>
    <th colspan="2" align="left"><strong>Получать подробности пункта сводки</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу попросить Агента подробнее раскрыть выбранный пункт сводки, чтобы изучить его без ручного поиска исходного материала.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-20.01</strong></td>
    <td>По запросу пользователя Агент получает дополнительные сведения о выбранном пункте у связанного источника и показывает пояснение со ссылкой на источник.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-20.02</strong></td>
    <td>При отсутствии ссылки, подходящего инструмента или доступа к источнику Агент сообщает об ограничении и показывает сохранённые сведения.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="12" valign="top" nowrap><strong>E6</strong></th>
    <th colspan="3" align="left"><strong>Ответы по истории</strong></th>
  </tr>
  <tr>
    <th id="us-21" rowspan="6" valign="top" nowrap>US-21</th>
    <th colspan="2" align="left"><strong>Получать ответы по истории сводок</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу задавать вопросы по истории сводок, чтобы находить накопленную информацию по теме за нужный период.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-21.01</strong></td>
    <td>Ответ Агента по истории содержит ссылки на использованные информационные сводки, их даты и подписки.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-21.02</strong></td>
    <td>При отсутствии подходящих сведений в истории Агент сообщает об этом пользователю.</td>
  </tr>
  <tr>
    <th id="us-22" rowspan="5" valign="top" nowrap>US-22</th>
    <th colspan="2" align="left"><strong>Находить первое упоминание события</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как пользователь, я хочу узнавать дату первого упоминания события в сводках, чтобы восстанавливать хронологию.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-22.01</strong></td>
    <td>В ответе на вопрос о первом упоминании события Агент указывает дату самой ранней сохранённой сводки с этим событием в заданном периоде.</td>
  </tr>
</tbody>
<tbody>
  <tr>
    <th rowspan="17" valign="top" nowrap><strong>E7</strong></th>
    <th colspan="3" align="left"><strong>Качество и эксплуатация</strong></th>
  </tr>
  <tr>
    <th id="us-23" rowspan="5" valign="top" nowrap>US-23</th>
    <th colspan="2" align="left"><strong>Проверять качество после изменений</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как аналитик, я хочу проверять сценарии работы системы после изменений, чтобы выявлять ухудшение качества информационных сводок.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-23.01</strong></td>
    <td>После выполнения набора проверок для каждого сценария отображается результат. Успешные проверки можно отличить от неуспешных.</td>
  </tr>
  <tr>
    <th id="us-24" rowspan="5" valign="top" nowrap>US-24</th>
    <th colspan="2" align="left"><strong>Автоматически оценивать качество сводок</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как аналитик, я хочу получать автоматическую оценку качества информационных сводок, чтобы сократить объём ручной проверки.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>S</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-24.01</strong></td>
    <td>Для сформированной информационной сводки автоматически сохраняются оценки полноты, точности и удобства по шкале от 1 до 5.</td>
  </tr>
  <tr>
    <th id="us-25" rowspan="6" valign="top" nowrap>US-25</th>
    <th colspan="2" align="left"><strong>Контролировать обращения к языковой модели</strong></th>
  </tr>
  <tr>
    <td valign="top"><strong>История</strong></td>
    <td>Как разработчик, я хочу видеть количество обращений Агента к языковой модели и использованных токенов, чтобы контролировать доступный лимит.</td>
  </tr>
  <tr>
    <td valign="top"><strong>Приоритет</strong></td>
    <td>M</td>
  </tr>
  <tr>
    <td colspan="2"><strong>Критерии приёмки</strong></td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-25.01</strong></td>
    <td>Разработчику доступно количество обращений Агента к языковой модели и использованных токенов.</td>
  </tr>
  <tr>
    <td valign="top"><strong>AC-25.02</strong></td>
    <td>При достижении 80% установленного лимита обращений отображается предупреждение.</td>
  </tr>
</tbody>
</table>
