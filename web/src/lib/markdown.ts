import { createMarkdown } from './createMarkdown'
import { applyImageWidth } from './imageWidth'
import container from 'markdown-it-container'
import hljs from 'highlight.js/lib/common'
import DOMPurify from 'dompurify'
import { articleUrl } from './catalog'
import type { PublicPost } from '../types'

const md = createMarkdown().use(container, 'code-group')
const escape = md.utils.escapeHtml

function highlighted(range: string, line: number) {
  return range.split(',').some(segment => {
    const [start, end = start] = segment.split('-').map(Number)
    return start <= line && line <= end
  })
}

md.renderer.rules.fence = (tokens, i) => {
  const { content, info } = tokens[i]
  const lang = info.trim().split(/[\s{[]/)[0]
  if (lang.toLowerCase() === 'mermaid') return '<pre class="diagram">' + escape(content) + '</pre>'
  const label = info.match(/\[([^\]]+)\]/)?.[1] || ''
  const range = info.match(/\{([\d,\s-]+)\}/)?.[1] || ''
  const lines = content.replace(/\n$/, '').split('\n')
  const code = lines.map((line, index) => {
    const text = hljs.getLanguage(lang) ? hljs.highlight(line, { language: lang }).value : escape(line)
    const cls = lang === 'diff' && /^[+-]/.test(line) ? (line[0] === '+' ? 'add' : 'del')
      : highlighted(range, index + 1) ? 'highlight' : ''
    return '<span class="line ' + cls + '">' + (text || ' ') + '</span>'
  }).join('\n')
  const button = (action: string, name: string) => '<button data-action="' + action + '">' + name + '</button>'
  return '<div class="snippet' + (lines.length > 20 ? ' folded' : '') + '"><div class="tools"><b>' +
    escape(label + ' ' + lang) + '</b>' + button('wrap','换行') + button('full','全屏') +
    button('copy','复制') + button('fold',lines.length > 20 ? '展开' : '收起') +
    '</div><pre><code>' + code + '</code></pre></div>'
}

md.renderer.rules.text = (tokens, i, _, env) =>
  escape(tokens[i].content).replace(/(!?)\[\[([^\]]+)]]/g, (_, embed, slug) => {
    const post = (env?.posts as Map<string, PublicPost>).get(slug)
    if (!post) return ''
    const link = '<a title="' + escape(post.excerpt) + '" href="' + escape(articleUrl(slug)) + '">' +
      escape(post.title) + '</a>'
    return embed ? '<span class="embed" data-post="' + escape(slug) + '">' + link + '</span>' : link
  })

export function renderMarkdown(body: string, posts: PublicPost[]) {
  const raw = md.render(body, { posts: new Map(posts.map(post => [post.slug, post])) })
  const fragment = DOMPurify.sanitize(raw, {
    RETURN_DOM_FRAGMENT: true,
    FORBID_TAGS: ['style', 'form', 'video', 'audio', 'source'],
    FORBID_ATTR: ['srcset'],
  })
  if (!fragment) throw new Error("无法解析正文")
  fragment.querySelectorAll('img').forEach(img => {
    const src = img.getAttribute('src') || ''
    applyImageWidth(img)
    if (!/^(?:https?:\/\/|\/covers\/|\/published\/images\/)/i.test(src)) img.remove()
    img.loading = 'lazy'
    img.tabIndex = 0
  })
  fragment.querySelectorAll('.code-group').forEach(group => {
    const tabs = document.createElement('div')
    tabs.className = 'tools'
    group.querySelectorAll<HTMLElement>('.snippet').forEach((snippet, i) => {
      const tab = document.createElement('button')
      tab.textContent = snippet.querySelector('b')?.textContent || String(i + 1)
      tab.dataset.tab = String(i)
      tab.setAttribute('aria-pressed', String(!i))
      tabs.append(tab)
      snippet.hidden = i !== 0
    })
    group.prepend(tabs)
  })
  return fragment
}

export { drawDiagrams } from './diagrams'
