import { lazy, Suspense } from 'react'
import { HttpError, InvalidResponseError, NetworkError } from '../api/client'
import { ErrorState, Loading } from './PageStates'

export function errorText(error: unknown) {
  if (error instanceof HttpError || error instanceof NetworkError || error instanceof InvalidResponseError) {
    return error.message
  }
  return 'Не удалось загрузить данные.'
}

export function Failure({ error, retry }: { error: unknown; retry?: () => void }) {
  return (
    <div className="failure">
      <ErrorState message={errorText(error)} />
      {retry && <button className="action" onClick={retry}>Повторить загрузку</button>}
    </div>
  )
}

export function dateTime(value: string, zone: string) {
  return new Intl.DateTimeFormat('ru-RU', {
    day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone: zone,
  }).format(new Date(value))
}

const Markdown = lazy(() => import('./Markdown'))

export function Formatted({ text }: { text: string }) {
  return <Suspense fallback={<Loading />}><Markdown text={text} /></Suspense>
}
