import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'
import { markdownNotes } from './markdownNotes'
import mark from 'markdown-it-mark'
import sub from 'markdown-it-sub'
import tasks from 'markdown-it-task-lists'
import alerts from 'markdown-it-github-alerts'
import container from 'markdown-it-container'
import { withMath } from './mathRenderer'
import { separateTableText } from './tableBoundary'

export function createMarkdown() {
  const md = new MarkdownIt({ html: true })
  separateTableText(md)
  md
    .use(markdownNotes).use(mark).use(sub).use(tasks).use(alerts)
    .use(withMath)
    .use(container, 'details', {
      render(tokens: { nesting: number, info: string }[], i: number) {
        const token = tokens[i]
        return token.nesting > 0
          ? '<details><summary>' + md.utils.escapeHtml(token.info.trim().slice(7).trim() || '展开') + '</summary>'
          : '</details>'
      },
    })
  // 先限制作者编写的 HTML，再对插件生成的完整片段做过滤。
  const rawHtml = (html: string) => DOMPurify.sanitize(html, {
    ALLOWED_TAGS: ['br', 'em', 'strong', 'mark', 'kbd', 'sup', 'sub', 'u', 'del', 'img', 'p', 'div', 'span', 'a', 'details', 'summary'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'title', 'width', 'height'],
    ALLOW_DATA_ATTR: false,
  })
  md.renderer.rules.html_block = md.renderer.rules.html_inline = (tokens, i) => {
    const text = tokens[i].content
    if (/^<\/?(?:details|summary|kbd|sup|sub|u|mark|em|strong)>$/i.test(text.trim())) return text
    return rawHtml(text)
  }
  for (const name of ['tip', 'warning', 'danger', 'info']) md.use(container, name)
  return md
}
