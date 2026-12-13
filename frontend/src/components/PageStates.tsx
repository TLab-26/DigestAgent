import './PageStates.css'

export function Loading({ message = 'Загрузка…' }: { message?: string }) {
  return (
    <p className="loading" role="status">
      <span aria-hidden="true" />
      {message}
    </p>
  )
}

export function EmptyState({ message }: { message: string }) {
  return <p role="status">{message}</p>
}

export function ErrorState({ message }: { message: string }) {
  return <p className="load-error" role="alert">{message}</p>
}
