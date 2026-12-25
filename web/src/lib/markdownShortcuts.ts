import { syntaxTree } from '@codemirror/language'
import { EditorSelection, EditorState, type StateCommand } from '@codemirror/state'
import { openSearchPanel, search, searchKeymap } from '@codemirror/search'
import type { EditorView, KeyBinding } from '@codemirror/view'

export function toggleEmphasis(marker: '*' | '**' | '~~' | '`' | '==' | '^' | '~'): StateCommand {
  return ({ state, dispatch }) => {
    if (state.readOnly) return false
    const size = marker.length
    const type = { '*': 'Emphasis', '**': 'StrongEmphasis', '~~': 'Strikethrough', '`': 'InlineCode',
      '==': 'Highlight', '^': 'Superscript', '~': 'Subscript' }[marker]
    const changes = state.changeByRange(range => {
      const { from, to, anchor, head } = range
      // 同时支持选中完整标记、选中内容，以及光标位于格式内部。
      let node = syntaxTree(state).resolveInner(from, 1)
      while (node.parent && (node.name !== type || node.to < to)) node = node.parent
      if (node.name === type && node.to >= to &&
          (state.selection.ranges.length === 1 || (node.from === from && node.to === to))) {
        const start = node.from, end = node.to
        const width = node.firstChild?.name === 'CodeMark' ? node.firstChild.to - start : size
        const adjust = (pos: number) => Math.max(start, Math.min(pos - width, end - 2 * width))
        return {
          changes: [{ from: start, to: start + width }, { from: end - width, to: end }],
          range: EditorSelection.range(adjust(anchor), adjust(head)),
        }
      }
      if (range.empty && from >= size && state.sliceDoc(from - size, to + size) === marker.repeat(2)) {
        return { changes: { from: from - size, to: to + size }, range: EditorSelection.cursor(from - size) }
      }
      return {
        changes: [{ from, insert: marker }, { from: to, insert: marker }],
        range: EditorSelection.range(anchor + size, head + size),
      }
    })
    dispatch(state.update(changes, { scrollIntoView: true, userEvent: 'input.format' }))
    return true
  }
}

function openReplace(view: EditorView) {
  openSearchPanel(view)
  const find = view.dom.querySelector<HTMLInputElement>('.cm-search input[name=search]')
  if (find?.value) view.dom.querySelector<HTMLInputElement>('.cm-search input[name=replace]')?.select()
  return true
}

export const markdownShortcuts: KeyBinding[] = [
  { key: 'Mod-b', run: toggleEmphasis('**') },
  { key: 'Mod-i', run: toggleEmphasis('*') },
  { key: 'Mod-h', scope: 'editor search-panel', run: openReplace },
  ...searchKeymap.filter(binding => ['Mod-f', 'Mod-g', 'Escape', 'F3'].includes(binding.key ?? '')),
]

export const documentSearch = [
  search({ top: true }),
  EditorState.phrases.of({
    Find: '查找', Replace: '替换为', next: '下一个', previous: '上一个', all: '全选',
    'match case': '区分大小写', regexp: '正则', 'by word': '全词',
    replace: '替换', 'replace all': '全部替换', close: '关闭查找',
  }),
]
