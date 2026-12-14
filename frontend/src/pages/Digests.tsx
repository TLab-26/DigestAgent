import { useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, NavLink, useLocation, useParams, useSearchParams } from 'react-router'
import { getDigest, listDigests, type Digest } from '../api/digests'
import { id } from '../api/schema'
import { dateTime, Failure, Formatted } from '../components/Content'
import { EmptyState, Loading } from '../components/PageStates'

export function groupTitle(item: Digest) {
  return item.scheduleTitle ?? (item.scheduleId ? `Расписание № ${item.scheduleId}` : 'Без расписания')
}

function useLibrary() {
  const result = useQuery({ queryKey: ['digests'], queryFn: ({ signal }) => listDigests(signal) })
  const groups = useMemo(() => {
    const map = new Map<string, Digest[]>()
    for (const digest of result.data ?? []) {
      const key = digest.scheduleId ?? 'none'
      if (!map.has(key)) map.set(key, [])
      map.get(key)?.push(digest)
    }
    return map
  }, [result.data])
  return { ...result, groups }
}

function Group({ group, items }: { group: string; items: Digest[] }) {
  const [limit, setLimit] = useState(5)
  return (
    <div className="group">
      <Link className="group-name" to={`/digests?group=${group}`}>{groupTitle(items[0])}</Link>
      {items.slice(0, limit).map(item =>
        <NavLink key={item.id} to={`/digests/${item.id}`} title={item.title}>
          {dateTime(item.createdAt, item.timezone)} · {item.title}
        </NavLink>)}
      {items.length > limit &&
        <button className="action" onClick={() => setLimit(limit + 5)}>Показать больше</button>}
    </div>
  )
}

export function DigestGroups() {
  const { groups, isPending, error, refetch } = useLibrary()
  return (
    <>
      {isPending && <Loading />}
      {error && <Failure error={error} retry={() => refetch()} />}
      {[...groups].map(([key, items]) => <Group key={key} group={key} items={items} />)}
    </>
  )
}

function Library() {
  const { data, groups, isPending, isFetching, error, refetch } = useLibrary()
  const [params, setParams] = useSearchParams()
  const group = params.get('group')
  const rows = group ? groups.get(group) ?? [] : data ?? []
  const pageSize = 10
  const pages = Math.ceil(rows.length / pageSize)
  const requested = Number(params.get('page'))
  const page = Math.max(1, Math.min(Number.isInteger(requested) ? requested : 1, pages))
  const title = group && rows.length ? groupTitle(rows[0]) : 'Сводки'

  function changePage(next: number) {
    const search = new URLSearchParams(params)
    search.set('page', String(next))
    setParams(search)
  }

  return (
    <section className="page">
      <title>{title + ' | DigestAgent'}</title>
      {group && <Link to="/digests">Все сводки</Link>}
      <div className="page-heading">
        <h1>{title}</h1>
        <button className="secondary" disabled={isFetching} onClick={() => refetch()}>Обновить</button>
      </div>
      {isPending && <Loading />}
      {error && <Failure error={error} />}
      {!error && data && !rows.length && <EmptyState message="Сводок пока нет." />}
      {rows.slice((page - 1) * pageSize, page * pageSize).map(item =>
        <Link className="issue-row" to={`/digests/${item.id}`} key={item.id} state={{ list: params.toString() }}>
          <div>
            <strong>{item.title}</strong>
            <div className="caption">{groupTitle(item)}</div>
          </div>
          <time dateTime={item.createdAt}>{dateTime(item.createdAt, item.timezone)} · {item.timezone}</time>
        </Link>)}
      {pages > 1 && <div className="pagination">
        <button className="secondary" disabled={page === 1} onClick={() => changePage(page - 1)}>Назад</button>
        <span>{page} из {pages}</span>
        <button className="secondary" disabled={page === pages} onClick={() => changePage(page + 1)}>Далее</button>
      </div>}
    </section>
  )
}

function Issue({ digestId }: { digestId: string }) {
  const { state } = useLocation()
  const list = typeof state?.list === 'string' && state.list ? '/digests?' + state.list : '/digests'
  const valid = id.safeParse(digestId).success
  const { data, error, isPending, refetch } = useQuery({
    queryKey: ['digest', digestId], enabled: valid,
    queryFn: ({ signal }) => getDigest(digestId, signal),
    gcTime: 0,
  })
  return (
    <article className="page">
      <title>{(data?.title ?? 'Выпуск') + ' | DigestAgent'}</title>
      <Link to={list}>К списку сводок</Link>
      {!valid ? <EmptyState message="Сводка не найдена." /> : isPending && <Loading />}
      {error && <Failure error={error} retry={() => refetch()} />}
      {data && <>
        <h1>{data.title}</h1>
        <p className="caption">{groupTitle(data)} · {dateTime(data.createdAt, data.timezone)} · {data.timezone}</p>
        {data.content ? <Formatted text={data.content} /> : <EmptyState message="В выпуске нет материалов." />}
      </>}
    </article>
  )
}

export default function Digests() {
  const { digestId } = useParams()
  return digestId ? <Issue digestId={digestId} /> : <Library />
}
