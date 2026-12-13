import { Link, useParams } from 'react-router'
import Icon, { type IconName } from '../components/Icon'

type PageProps = {
  icon: IconName
  title: string
  description: string
}

function Page({ icon, title, description }: PageProps) {
  return (
    <section>
      <title>{title + ' | DigestAgent'}</title>
      <div className="illustration" aria-hidden="true">
        <Icon name={icon} />
      </div>
      <h1>{title}</h1>
      <p>{description}</p>
    </section>
  )
}

export function Chat() {
  const { sessionId } = useParams()
  return sessionId
    ? <Page icon="chat" title={`Диалог ${sessionId}`} description="Здесь появится история переписки." />
    : <Page icon="chat" title="Новый диалог" description="Здесь можно будет обсудить новости и настроить сводки с агентом." />
}

export function Digests() {
  const { digestId } = useParams()
  return digestId
    ? <Page icon="digests" title={`Выпуск ${digestId}`} description="Здесь появится полный текст сводки." />
    : <Page icon="digests" title="Сводки" description="Здесь появятся выпуски сводок по вашим расписаниям." />
}

export function Schedules() {
  return <Page icon="schedules" title="Расписания" description="Здесь можно будет посмотреть, когда придёт следующая сводка." />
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
