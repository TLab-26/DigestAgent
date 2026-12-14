import { useEffect, useState } from 'react'
import { NavLink, useMatch } from 'react-router'
import SessionList from './SessionList'
import { DigestGroups } from '../pages/Digests'
import Icon from './Icon'
import ThemePicker from './ThemePicker'

const narrowScreen = window.matchMedia('(max-width: 680px)')

export default function Sidebar() {
  const chat = useMatch('/chat/*')
  const digests = useMatch('/digests/*')
  const [desktopOpen, setDesktopOpen] = useState(true)
  const [mobileOpen, setMobileOpen] = useState(false)
  const [narrow, setNarrow] = useState(narrowScreen.matches)

  useEffect(() => {
    function resize() {
      setNarrow(narrowScreen.matches)
      setMobileOpen(false)
    }

    narrowScreen.addEventListener('change', resize)
    return () => narrowScreen.removeEventListener('change', resize)
  }, [])

  const expanded = narrow ? mobileOpen : desktopOpen
  const setExpanded = narrow ? setMobileOpen : setDesktopOpen
  const closeMobile = () => setMobileOpen(false)
  const action = expanded ? 'Свернуть панель' : 'Развернуть панель'

  return (
    <aside
      className={narrow && expanded ? 'sidebar-overlay' : undefined}
      onBlur={event => {
        if (event.relatedTarget && !event.currentTarget.contains(event.relatedTarget)) {
          closeMobile()
        }
      }}
    >
      <header>
        <img src="/favicon.svg" width="30" height="30" alt="" />
        <span>DigestAgent</span>
        <button type="button" aria-label={action} title={action}
          aria-expanded={expanded} aria-controls="panel" onClick={() => setExpanded(!expanded)}>
          <Icon name="panel" />
        </button>
      </header>
      <div id="panel" hidden={!expanded}>
        <nav aria-label="Основная навигация">
          <NavLink onClick={closeMobile} className="new-chat" to="/chat" end><Icon name="plus" />Новый диалог</NavLink>
          <NavLink onClick={closeMobile} to="/digests"><Icon name="digests" />Сводки</NavLink>
          <NavLink onClick={closeMobile} to="/schedules"><Icon name="schedules" />Расписания</NavLink>
        </nav>
        <div className="side-list" onClick={event => {
          if (event.target instanceof Element && event.target.closest('a')) closeMobile()
        }}>
          {chat && <SessionList />}
          {digests && <DigestGroups />}
        </div>
        <ThemePicker />
      </div>
    </aside>
  )
}
