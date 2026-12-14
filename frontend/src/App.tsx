import { useLayoutEffect, useRef } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { BrowserRouter, Link, Navigate, Route, Routes, useLocation } from 'react-router'
import Sidebar from './components/Sidebar'
import Chat from './pages/chat/Chat'
import Digests from './pages/Digests'
import Schedules from './pages/Schedules'

const client = new QueryClient({
  defaultOptions: { queries: { retry: false, networkMode: 'always' }, mutations: { retry: false, networkMode: 'always' } },
})

function Workspace() {
  const { pathname, search } = useLocation()
  const main = useRef<HTMLElement>(null)
  useLayoutEffect(() => {
    main.current?.scrollTo(0, 0)
  }, [pathname, search])
  return (
    <main ref={main}>
      <Routes>
        <Route path="/" element={<Navigate to="/chat" replace />} />
        <Route path="/chat/:sessionId?" element={<Chat />} />
        <Route path="/digests/:digestId?" element={<Digests />} />
        <Route path="/schedules" element={<Schedules />} />
        <Route path="*" element={<section className="page">
          <title>Страница не найдена | DigestAgent</title>
          <h1>Страница не найдена</h1>
          <Link to="/chat">Вернуться в чат</Link>
        </section>} />
      </Routes>
    </main>
  )
}

export default function App() {
  return (
    <QueryClientProvider client={client}>
      <BrowserRouter>
        <Sidebar />
        <Workspace />
      </BrowserRouter>
    </QueryClientProvider>
  )
}
