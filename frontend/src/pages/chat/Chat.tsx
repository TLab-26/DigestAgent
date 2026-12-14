import { useLayoutEffect, useMemo, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { createSession, getHistory, sendMessage } from '../../api/chat'
import { HttpError } from '../../api/client'
import { id } from '../../api/schema'
import { errorText, Failure } from '../../components/Content'
import { EmptyState, ErrorState, Loading } from '../../components/PageStates'
import { mergeItems, refreshHistory, running, type Timeline } from './history'
import Message, { groupMessages } from './Message'

function Conversation({ session }: { session?: string }) {
  const navigate = useNavigate()
  const cache = useQueryClient()
  const key = ['history', session]
  const [text, setText] = useState('')
  const [notice, setNotice] = useState('')
  const [older, setOlder] = useState(false)
  const [olderError, setOlderError] = useState('')
  const feed = useRef<HTMLDivElement>(null)
  const pinned = useRef(true)
  const messages = useRef<HTMLDivElement>(null)
  const anchor = useRef<number | null>(null)

  const history = useQuery({
    queryKey: key, enabled: !!session,
    queryFn: async ({ signal }) => {
      const previous = cache.getQueryData<Timeline>(key)
      const result = await refreshHistory(session!, signal, previous)
      // Older messages may have arrived while this poll was in flight.
      const current = cache.getQueryData<Timeline>(key)
      if (current && previous && current.before !== previous.before) {
        result.items = mergeItems(current.items, result.items)
        result.before = current.before
      }
      return result
    },
    gcTime: 0,
    refetchInterval: query => {
      const error = query.state.error
      if (error instanceof HttpError && error.status === 404) return false
      if (error instanceof HttpError && error.retryAfterSeconds) return error.retryAfterSeconds * 1000
      return running(query.state.data?.latest) ? 1000 : 4000
    },
  })
  const { data } = history
  const waiting = running(data?.latest)

  const send = useMutation({
    mutationFn: async (content: string) => {
      let target = session
      if (!target) {
        try {
          target = (await createSession(Array.from(content).slice(0, 70).join(''))).id
        } catch (error) {
          await cache.invalidateQueries({ queryKey: ['sessions'] })
          throw error
        }
        void cache.invalidateQueries({ queryKey: ['sessions'] })
      }
      try {
        const operation = await sendMessage(target, content)
        void cache.invalidateQueries({ queryKey: ['history', target] })
        return { target, operation, error: null }
      } catch (error) {
        // A conflict or lost response may mean a request is already in progress.
        await cache.invalidateQueries({ queryKey: ['history', target] })
        return { target, operation: null, error: errorText(error) }
      }
    },
    retry: false,
  })

  function submit() {
    const content = text.trim()
    if (!content || disabled) return
    setNotice('')
    send.mutate(content, {
      onSuccess({ target, operation, error }) {
        const message = error ? error + ' Проверьте историю перед повторной отправкой.' : ''
        if (!session) {
          navigate('/chat/' + target, { replace: true, state: { message, draft: error ? content : '' } })
          return
        }
        if (operation) {
          setText('')
          pinned.current = true
          cache.setQueryData<Timeline>(key, current => {
            if (!current || current.latest?.requestId === operation.requestId) return current
            return { ...current, latest: operation }
          })
        }
        setNotice(message)
      },
      onError(error) {
        setNotice(errorText(error) + ' Проверьте список диалогов перед повторной отправкой.')
      },
    })
  }

  const location = useLocation()
  useLayoutEffect(() => {
    if (!location.state?.message) return
    setNotice(location.state.message)
    setText(location.state.draft)
    navigate(location.pathname, { replace: true, state: null })
  }, [location, navigate])

  async function loadOlder() {
    if (!session || !data?.before || older) return
    setOlder(true)
    setOlderError('')
    try {
      const beforeSequence = data.before
      const page = await cache.fetchQuery({
        queryKey: ['older', session, beforeSequence], gcTime: 0,
        queryFn: ({ signal }) => getHistory(session, signal, { beforeSequence }),
      })
      const node = feed.current
      if (!node) return
      anchor.current = node.scrollHeight - node.scrollTop
      cache.setQueryData<Timeline>(key, current => current && {
        ...current, items: mergeItems(page.items, current.items), before: page.nextBeforeSequence,
      })
    } catch (error) {
      setOlderError(errorText(error))
    } finally {
      setOlder(false)
    }
  }

  useLayoutEffect(() => {
    const node = feed.current
    if (!node) return
    if (anchor.current !== null) {
      node.scrollTop = node.scrollHeight - anchor.current
      anchor.current = null
    } else if (pinned.current) node.scrollTop = node.scrollHeight
  }, [data?.items, waiting, send.isPending])

  useLayoutEffect(() => {
    const node = feed.current
    if (!node || !messages.current) return
    const observer = new ResizeObserver(() => {
      // Keep the start of expanded tool output in view.
      if (node.querySelector('.answer-details[open]')) return
      if (pinned.current) node.scrollTop = node.scrollHeight
    })
    observer.observe(messages.current)
    return () => observer.disconnect()
  }, [])

  const groups = useMemo(() => groupMessages(data?.items ?? []), [data?.items])
  const disabled = send.isPending || waiting || (!!session && (!data || !!history.error))
  const pending = send.isPending || waiting
  return (
    <section className={session ? 'chat' : 'chat welcome'}>
      <title>{session ? 'Диалог | DigestAgent' : 'Новый диалог | DigestAgent'}</title>
      {session ? (
        <div className="feed" ref={feed} onScroll={event => {
          const el = event.currentTarget
          pinned.current = el.scrollHeight - el.scrollTop - el.clientHeight < 60
        }}>
          <div className="messages" ref={messages}>
            {history.isPending && <Loading />}
            {data?.before && <button className="action" disabled={older} onClick={loadOlder}>
              {older ? 'Загрузка…' : 'Показать предыдущие сообщения'}
            </button>}
            {olderError && <ErrorState message={olderError} />}
            {groups.map(group =>
              <Message key={group.id} group={group} update={group.item?.digest ? data?.updates[group.item.digest.id] : undefined} />)}
            {data && !data.items.length && !pending && <EmptyState message="В диалоге пока нет сообщений." />}
            {data?.latest?.status === 'failed' && <ErrorState message={data.latest.error?.message ?? 'Агент не смог ответить.'} />}
            {pending && <Loading message={send.isPending ? 'Отправляем сообщение…' : 'Агент готовит ответ…'} />}
          </div>
        </div>
      ) : (
        <h1>Что собрать в сводку?</h1>
      )}
      <div className="compose-area">
        {history.error && <Failure error={history.error} retry={() => history.refetch()} />}
        {notice && <ErrorState message={notice} />}
        {!session && send.isPending && <Loading message="Отправляем сообщение…" />}
        <form className="composer" onSubmit={event => { event.preventDefault(); submit() }}>
          <textarea aria-label="Сообщение" value={text} rows={1}
            placeholder="Написать сообщение…" readOnly={send.isPending}
            onChange={event => setText(event.target.value)}
            onKeyDown={event => {
              if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                event.preventDefault()
                submit()
              }
            }} />
          <button className="send" disabled={disabled || !text.trim()} aria-label="Отправить" title="Отправить">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
              strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M12 20V4m-7 7 7-7 7 7" />
            </svg>
          </button>
        </form>
      </div>
    </section>
  )
}

export default function Chat() {
  const { sessionId } = useParams()
  const location = useLocation()
  if (sessionId && !id.safeParse(sessionId).success) {
    return <div className="page">Диалог не найден. <Link to="/chat">Новый диалог</Link></div>
  }
  return <Conversation key={sessionId ?? location.key} session={sessionId} />
}
