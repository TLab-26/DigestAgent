import { useQuery } from '@tanstack/react-query'
import { NavLink } from 'react-router'
import { listSessions } from '../api/chat'
import { Failure } from './Content'
import { EmptyState, Loading } from './PageStates'

export default function SessionList() {
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['sessions'], queryFn: ({ signal }) => listSessions(signal),
  })
  return (
    <>
      <h2>Диалоги</h2>
      {isPending && <Loading />}
      {error && <Failure error={error} retry={() => refetch()} />}
      {!error && data?.length === 0 && <EmptyState message="Здесь появятся ваши диалоги." />}
      {data?.map(session =>
        <NavLink key={session.id} to={`/chat/${session.id}`} title={session.title}>{session.title}</NavLink>)}
    </>
  )
}
