import { BrowserRouter, Navigate, Route, Routes } from 'react-router'
import Sidebar from './components/Sidebar'
import { Chat, Digests, Schedules, NotFound } from './pages/Placeholders'

export default function App() {
  return (
    <BrowserRouter>
      <Sidebar />
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/chat" replace />} />
          <Route path="/chat/:sessionId?" element={<Chat />} />
          <Route path="/digests/:digestId?" element={<Digests />} />
          <Route path="/schedules" element={<Schedules />} />
          <Route path="*" element={<NotFound />} />
        </Routes>
      </main>
    </BrowserRouter>
  )
}
