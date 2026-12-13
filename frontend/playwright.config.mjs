import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests/browser',
  use: { channel: 'chrome', baseURL: 'http://127.0.0.1:14393' },
  webServer: {
    command: 'npm run preview -- --host 127.0.0.1 --port 14393 --strictPort --bypass-lock',
    url: 'http://127.0.0.1:14393',
  },
})
