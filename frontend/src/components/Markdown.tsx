import { memo } from 'react'
import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import { Link } from 'react-router'

export default memo(function Formatted({ text }: { text: string }) {
  return (
    <div className="markdown">
      <Markdown skipHtml remarkPlugins={[remarkGfm]} components={{
        img: ({ alt }) => <>{alt}</>,
        a: ({ href, children }) => {
          if (!href) return <>{children}</>
          if (/^\/digests\/[1-9]\d*$/.test(href)) return <Link to={href}>{children}</Link>
          return <a href={href} target="_blank" rel="noopener noreferrer">{children}</a>
        },
      }}>{text}</Markdown>
    </div>
  )
})
