import { useState } from 'react'
import { NavLink } from 'react-router'
import Icon from './Icon'
import ThemePicker from './ThemePicker'

export default function Sidebar() {
  const [expanded, setExpanded] = useState(true)
  const action = expanded ? 'Свернуть панель' : 'Развернуть панель'

  return (
    <aside>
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
          <NavLink className="new-chat" to="/chat" end><Icon name="plus" />Новый диалог</NavLink>
          <NavLink to="/digests"><Icon name="digests" />Сводки</NavLink>
          <NavLink to="/schedules"><Icon name="schedules" />Расписания</NavLink>
        </nav>
        <ThemePicker />
      </div>
    </aside>
  )
}
