const paths = {
  panel: 'M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2ZM9 4v16',
  plus: 'M5 12h14M12 5v14',
  chat: 'M7 18 3 21V7q0-3 3-3h12q3 0 3 3v8q0 3-3 3ZM8 9h8M8 13h5',
  digests: 'M2 3h15v15a3 3 0 0 0 6 0V8h-6M20 21H5a3 3 0 0 1-3-3V3M6 8h7M6 12h7M6 16h4',
  schedules: 'M5 5h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V7q0-2 2-2ZM3 10h18M8 3v4M16 3v4M8 14h1M12 14h1M16 14h1M8 17.5h1M12 17.5h1',
  monitor: 'M4 3h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V5q0-2 2-2ZM12 17v4M8 21h8',
  copy: 'M9 10a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2ZM15 5V4a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h1',
  check: 'M4 12l5 5L20 6',
  chevronDown: 'M6 9l6 6 6-6',
}

export type IconName = keyof typeof paths

export default function Icon({ name }: { name: IconName }) {
  return (
    <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round">
      <path d={paths[name]} />
    </svg>
  )
}
