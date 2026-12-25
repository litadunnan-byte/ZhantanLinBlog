import type MarkdownIt from 'markdown-it'
import footnote from 'markdown-it-footnote'
import sup from 'markdown-it-sup'

export function markdownNotes(md: InstanceType<typeof MarkdownIt>) {
  md.use(footnote)
  // 上标插件默认先于脚注执行，会把同一行两处 ^[正文] 的 ^ 配成上标。
  const ruler = md.inline.ruler
  const existing = new Set(ruler.getRules(''))
  md.use(sup)
  const superscript = ruler.getRules('').find(rule => !existing.has(rule))
  if (!superscript) throw new Error('未找到 Markdown 上标规则')
  ruler.at('sup', (state, silent) =>
    !state.src.startsWith('^[', state.pos) && superscript(state, silent))
}
