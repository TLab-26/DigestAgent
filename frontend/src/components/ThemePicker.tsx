import { useState } from 'react'
import Icon from './Icon'

function readTheme() {
  try {
    const value = localStorage.getItem('digestagent.theme')
    if (value === 'dark' || value === 'light') return value
  } catch {
    // Browser storage may be disabled.
  }
  return 'system'
}

export default function ThemePicker() {
  const [theme, setTheme] = useState<string>(readTheme)

  function changeTheme(value: string) {
    setTheme(value)
    try {
      localStorage.setItem('digestagent.theme', value)
    } catch {
      // Keep the choice in memory if persistence is unavailable.
    }
  }

  return (
    <label className="theme" data-theme={theme}>
      <Icon name="monitor" />
      <select aria-label="Тема интерфейса" value={theme} onChange={event => changeTheme(event.target.value)}>
        <option value="system">Как в браузере</option>
        <option value="light">Светлая</option>
        <option value="dark">Тёмная</option>
      </select>
      <Icon name="chevronDown" />
    </label>
  )
}
