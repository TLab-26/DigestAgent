import { Link, useParams, useSearchParams } from 'react-router'
import Icon, { type IconName } from '../components/Icon'
import { EmptyState, ErrorState, Loading } from '../components/PageStates'

type PageProps = {
  icon: IconName
  title: string
  description: string
  empty: string
  error: string
}

function Page({ icon, title, description, empty, error }: PageProps) {
  const [params] = useSearchParams()
  const preview = import.meta.env.DEV ? params.get('preview') : null
  let content = <p>{description}</p>
  if (preview === 'loading') content = <Loading />
  if (preview === 'empty') content = <EmptyState message={empty} />
  if (preview === 'error') content = <ErrorState message={error} />

  return (
    <section>
      <title>{title + ' | DigestAgent'}</title>
      <div className="illustration" aria-hidden="true">
        <Icon name={icon} />
      </div>
      <h1>{title}</h1>
      {content}
    </section>
  )
}

export function Chat() {
  const { sessionId } = useParams()
  return (
    <Page
      icon="chat"
      title={sessionId ? `Диалог ${sessionId}` : 'Новый диалог'}
      description={sessionId
        ? 'Здесь появится история переписки.'
        : 'Здесь можно будет обсудить новости и настроить сводки с агентом.'}
      empty="В диалоге пока нет сообщений."
      error="Не удалось загрузить сообщения."
    />
  )
}

export function Digests() {
  const { digestId } = useParams()
  return (
    <Page
      icon="digests"
      title={digestId ? `Выпуск ${digestId}` : 'Сводки'}
      description={digestId
        ? 'Здесь появится полный текст сводки.'
        : 'Здесь появятся выпуски сводок по вашим расписаниям.'}
      empty={digestId ? 'В выпуске нет материалов.' : 'Сводок пока нет.'}
      error={digestId ? 'Не удалось загрузить выпуск.' : 'Не удалось загрузить сводки.'}
    />
  )
}

export function Schedules() {
  return (
    <Page
      icon="schedules"
      title="Расписания"
      description="Здесь можно будет посмотреть, когда придёт следующая сводка."
      empty="Расписаний пока нет."
      error="Не удалось загрузить расписания."
    />
  )
}

export function NotFound() {
  return (
    <section>
      <title>Страница не найдена | DigestAgent</title>
      <h1>Страница не найдена</h1>
      <Link to="/chat">Вернуться в чат</Link>
    </section>
  )
}
