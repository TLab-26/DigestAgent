import { memo, useEffect, useRef, useState } from 'react'
import Icon from '../../components/Icon'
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

type Group = { id: string; steps: ChatItem[]; item?: ChatItem }

export function groupMessages(items: ChatItem[]) {
  const groups: Group[] = []
  let pending: Group | undefined
  for (const item of items) {
    if (!item.digest && (item.role === 'tool' || item.toolCalls.length)) {
      if (!pending) {
        pending = { id: item.id, steps: [] }
        groups.push(pending)
      }
      pending.steps.push(item)
    } else {
      if (pending && item.role === 'assistant' && !item.digest) pending.item = item
      else groups.push({ id: item.id, steps: [], item })
      pending = undefined
    }
  }
  return groups
}

function CopyAnswer({ text }: { text: string }) {
  const [status, setStatus] = useState('')
  useEffect(() => {
    if (!status) return
    const timer = setTimeout(() => setStatus(''), 2500)
    return () => clearTimeout(timer)
  }, [status])

  async function copy() {
    try {
      await navigator.clipboard.writeText(text)
      setStatus('Скопировано')
    } catch {
      setStatus('Не удалось скопировать')
    }
  }

  return (
    <div className="copy-answer">
      <button type="button" onClick={copy} title="Скопировать ответ" aria-label="Скопировать ответ">
        <Icon name={status === 'Скопировано' ? 'check' : 'copy'} />
      </button>
      <span role="status">{status}</span>
    </div>
  )
}

// Older replies sometimes quote the scheduler's list entries verbatim.
function splitScheduleDetails(content: string) {
  const entries: string[] = []
  const text = content.replace(/^([-*] )\[id=\d+\] («[^»\n]+») — cron\s*`[^`\n]+`(, [^\n]*)?$/gm,
    (line, bullet, title, source) => {
      entries.push(line.slice(2))
      return bullet + title + (source ?? '')
    })
  return { text, entries }
}

export default memo(function Message({ group, update }: { group: Group; update?: string }) {
  const { item, steps } = group
  if (item?.digest) return <DigestCard original={item.digest} update={update} content={item.content ?? ''} />
  if (item?.role === 'user') return <div className="user-message plain">{item.content}</div>
  const { text, entries } = splitScheduleDetails(item?.content ?? '')
  return (
    <div>
      {(steps.length > 0 || entries.length > 0) && (
        <details className="answer-details">
          <summary>Служебная информация <Icon name="chevronDown" /></summary>
          {entries.length > 0 && <pre>{entries.join('\n')}</pre>}
          {steps.map(step => (
            <div key={step.id}>
              {step.role === 'tool' && <div>Результат инструмента · {step.toolCallId}</div>}
              {step.content && <pre>{step.content}</pre>}
              {step.toolCalls.map((tool, i) =>
                <div key={tool.id ?? i}>
                  <div>Вызов инструмента · {tool.name}</div>
                  <div className="caption">{tool.id}</div>
                  <pre>{typeof tool.arguments === 'string' ? tool.arguments : JSON.stringify(tool.arguments, null, 2)}</pre>
                </div>)}
            </div>
          ))}
        </details>
      )}
      {text && <><Formatted text={text} /><CopyAnswer text={text} /></>}
    </div>
  )
})
