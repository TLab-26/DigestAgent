import { memo, useRef } from 'react'
import { Link } from 'react-router'
import type { ChatItem } from '../../api/chat'
import { useQuery } from '@tanstack/react-query'
import { getDigest, type Digest } from '../../api/digests'
import { dateTime, Formatted, Failure } from '../../components/Content'

function DigestCard({ original, content, update }: { original: Digest; content: string; update?: string }) {
  const { data, error, refetch } = useQuery({
    queryKey: ['updated-digest', original.id, update],
    queryFn: ({ signal }) => getDigest(original.id, signal),
    enabled: !!update,
    refetchInterval: query => query.state.error ? 10000 : false,
  })
  const digest = data ?? original
  const text = data?.content ?? content
  const dialog = useRef<HTMLDialogElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const title = digest.scheduleTitle ?? digest.title
  const date = dateTime(digest.createdAt, digest.timezone)
  const excerpt = text.split(/\n\s*\n/).find(block => block.trim() && !block.startsWith('#')) ?? text

  return (
    <article className="digest-card">
      <div className="caption">Сводка · {date} · {digest.timezone}</div>
      <h2>{title}</h2>
      {error && <Failure error={error} retry={() => refetch()} />}
      <Formatted text={excerpt.length > 420 ? excerpt.slice(0, 420) + '…' : excerpt} />
      <div className="card-actions">
        <button className="secondary" onClick={() => {
          dialog.current?.showModal()
          heading.current?.focus()
        }}>Читать полностью</button>
        <Link to={`/digests/${digest.id}`}>Открыть выпуск</Link>
      </div>
      <dialog ref={dialog} aria-labelledby={'issue-' + digest.id}>
        <div className="page-heading">
          <h2 id={'issue-' + digest.id} tabIndex={-1} ref={heading}>{digest.title}</h2>
          <button className="secondary" onClick={() => dialog.current?.close()}>Закрыть</button>
        </div>
        <p className="caption">{title} · {date} · {digest.timezone}</p>
        <Formatted text={text} />
      </dialog>
    </article>
  )
}

export default memo(function Message({ item, update }: { item: ChatItem; update?: string }) {
  if (item.digest) return <DigestCard original={item.digest} update={update} content={item.content ?? ''} />
  if (item.role === 'user') return <div className="user-message plain">{item.content}</div>
  if (item.role === 'tool') return (
    <details>
      <summary>Результат инструмента · {item.toolCallId}</summary>
      <pre>{item.content}</pre>
    </details>
  )
  return (
    <div>
      {item.content && <Formatted text={item.content} />}
      {item.toolCalls.map((tool, i) =>
        <details key={tool.id ?? i}>
          <summary>Вызов инструмента · {tool.name}</summary>
          <div className="caption">{tool.id}</div>
          <pre>{typeof tool.arguments === 'string' ? tool.arguments : JSON.stringify(tool.arguments, null, 2)}</pre>
        </details>)}
    </div>
  )
})
