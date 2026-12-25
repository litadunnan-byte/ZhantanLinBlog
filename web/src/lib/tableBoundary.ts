import type { MarkdownConfig } from '@lezer/markdown'
import type MarkdownIt from 'markdown-it'

// 普通段落不需要额外空行。只有包含未转义分隔符的行才能延续表格。
function hasSeparator(text: string) {
  for (let i = 0; i < text.length; i++) {
    if (text[i] === '\\') i++
    else if (text[i] === '|') return true
  }
  return false
}

export const tableBoundary: MarkdownConfig = {
  parseBlock: [{
    name: 'TableBoundary',
    endLeaf(_, line, leaf) {
      if (hasSeparator(line.text)) return false
      const firstBreak = leaf.content.indexOf('\n')
      if (firstBreak < 0 || !hasSeparator(leaf.content.slice(0, firstBreak))) return false
      const end = leaf.content.indexOf('\n', firstBreak + 1)
      const divider = leaf.content.slice(firstBreak + 1, end < 0 ? undefined : end)
      return divider.includes('|') && /^[\s|:-]+$/.test(divider)
    },
  }],
}

export function separateTableText(md: InstanceType<typeof MarkdownIt>) {
  // markdown-it 的表格和引用共用终止规则，限定为表格内的探测调用。
  md.block.ruler.before('table', 'table_boundary', (state, line, _, silent) =>
    silent && state.parentType === 'table' && !hasSeparator(state.src.slice(state.bMarks[line], state.eMarks[line])),
  { alt: ['blockquote'] })
}
