import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { listSchedules } from '../api/schedules'
import { dateTime, Failure } from '../components/Content'
import { EmptyState, Loading } from '../components/PageStates'

const states = { active: 'Активно', paused: 'Приостановлено', deleted: 'Удалено' }
const sources = { ACTIVE: 'Подключён', UNAVAILABLE: 'Недоступен', ERROR: 'Ошибка' }

function frequency(cron: string) {
  const match = /^0 (\d{1,2}) (\d{1,2}) \* \* (\*|MON-FRI|1-5)$/.exec(cron)
  if (!match) return 'Cron · ' + cron
  const days = match[3] === '*' ? 'Ежедневно' : 'По будням'
  return days + ' в ' + match[2].padStart(2, '0') + ':' + match[1].padStart(2, '0')
}

export default function Schedules() {
  const { data, isPending, error, refetch, isFetching } = useQuery({
    queryKey: ['schedules'], queryFn: ({ signal }) => listSchedules(signal),
    refetchInterval: 15000,
  })

  return (
    <section className="page">
      <title>Расписания | DigestAgent</title>
      <div className="page-heading">
        <h1>Расписания</h1>
        <button className="secondary" disabled={isFetching} onClick={() => refetch()}>Обновить</button>
      </div>
      {isPending && <Loading />}
      {error && <Failure error={error} />}
      {data?.length === 0 && !error && <EmptyState message="Расписаний пока нет." />}
      {data && <p className="caption">Создать или изменить расписание можно <Link to="/chat">в чате</Link>.</p>}
      {data?.map(row =>
        <article className="schedule" key={row.id}>
          <div className="page-heading">
            <h2>{row.title}</h2>
            <span className={'badge ' + row.state}>{states[row.state]}</span>
          </div>
          <p>{frequency(row.cronExpression)} · {row.timezone}</p>
          <dl>
            <dt>Источники</dt>
            <dd>{row.sources.length ? row.sources.map(source =>
              <div key={source.id}>{source.name} · {sources[source.status]}</div>) : 'Не указаны'}</dd>
            <dt>Последний успешный запуск</dt>
            <dd>{row.lastRunAt ? dateTime(row.lastRunAt, row.timezone) : 'Ещё не было'}</dd>
            {row.state === 'active' && <>
              <dt>Следующий запуск</dt>
              <dd>{row.nextRunAt ? dateTime(row.nextRunAt, row.timezone) : 'Не назначен'}</dd>
            </>}
          </dl>
          {row.lastError && <p className="load-error">{dateTime(row.lastError.occurredAt, row.timezone)} · {row.lastError.message}</p>}
          <details>
            <summary>Параметры генерации</summary>
            <p className="plain">{row.promptTemplate}</p>
            <p className="caption">Cron · {row.cronExpression}</p>
            {row.sources.map(source => <p key={source.id}>{source.name} · {source.url}</p>)}
          </details>
          {row.originSessionId && <Link to={`/chat/${row.originSessionId}`}>Перейти в диалог</Link>}
        </article>)}
    </section>
  )
}
