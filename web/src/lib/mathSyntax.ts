import type { MarkdownConfig } from '@lezer/markdown'

export const mathSyntax: MarkdownConfig = {
  defineNodes: ['InlineMath', { name: 'DisplayMath', block: true }],
  parseInline: [{
    name: 'InlineMath',
    parse(cx, next, pos) {
      if (next !== 36) return -1
      const start = pos - cx.offset
      const text = cx.text
      if (/[\w$]/.test(text[start - 1] ?? '') || /[\s$]/.test(text[start + 1] ?? '')) return -1
      for (let i = start + 1; i < text.length && text[i] !== '\n'; i++) {
        if (text[i] === '\\' && text[i + 1] !== '\n') { i++; continue }
        if (text[i] !== '$') continue
        if (/\s/.test(text[i - 1]) || /[\w$]/.test(text[i + 1] ?? '')) return -1
        return cx.addElement(cx.elt('InlineMath', pos, cx.offset + i + 1))
      }
      return -1
    },
  }],
  parseBlock: [{
    name: 'DisplayMath',
    endLeaf: (_, line, leaf) => !leaf.content.startsWith('$$') && line.text.trimStart().startsWith('$$'),
    leaf(_, first) {
      if (!first.content.startsWith('$$')) return null
      const complete = (text: string) => text.trimEnd().length > 4 && text.trimEnd().endsWith('$$')
      return {
        nextLine(cx, line, leaf) {
          if (complete(leaf.content)) return this.finish(cx, leaf)
          if (!line.text.trimEnd().endsWith('$$')) return false
          const end = cx.lineStart + line.text.length
          cx.nextLine()
          cx.addLeafElement(leaf, cx.elt('DisplayMath', leaf.start, end))
          return true
        },
        finish(cx, leaf) {
          if (!complete(leaf.content)) return false
          cx.addLeafElement(leaf, cx.elt('DisplayMath', leaf.start, leaf.start + leaf.content.length))
          return true
        },
      }
    },
  }],
}
