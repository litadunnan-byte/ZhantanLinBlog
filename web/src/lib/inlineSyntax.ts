import { Subscript, Superscript, type DelimiterType, type MarkdownConfig } from '@lezer/markdown'

const highlight: DelimiterType = { resolve: 'Highlight', mark: 'HighlightMark' }
const inline: MarkdownConfig = {
  defineNodes: ['Highlight', 'HighlightMark', 'NoteMarker'],
  parseInline: [{
    name: 'Highlight',
    parse(cx, next, pos) {
      if (next !== 61 || cx.char(pos + 1) !== 61 || cx.char(pos - 1) === 61 || cx.char(pos + 2) === 61) return -1
      const i = pos - cx.offset
      return cx.addDelimiter(highlight, pos, pos + 2,
        !/\s/.test(cx.text[i + 2] ?? ' '), !/\s/.test(cx.text[i - 1] ?? ' '))
    },
  }, {
    name: 'NoteMarker', before: 'Link',
    parse(cx, next, pos) {
      if (!((next === 91 && cx.char(pos + 1) === 94) || (next === 94 && cx.char(pos + 1) === 91))) return -1
      const i = pos - cx.offset
      const end = cx.text.indexOf(']', i + 2)
      if (end <= i + 2 || /[\n\[]/.test(cx.text.slice(i + 2, end)) ||
          (next === 91 && (cx.text[end + 1] === ':' || /\s/.test(cx.text.slice(i + 2, end))))) return -1
      return cx.addElement(cx.elt('NoteMarker', pos, cx.offset + end + 1))
    },
  }],
}

export const inlineSyntax = [inline, Superscript, Subscript]
