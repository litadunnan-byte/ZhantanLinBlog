import { syntaxTree } from '@codemirror/language'
import type { EditorState, StateCommand } from '@codemirror/state'
import { EditorView } from '@codemirror/view'

const pairs = new Map([
  ['(', ')'], ['[', ']'], ['{', '}'], ['（', '）'], ['【', '】'],
  ['「', '」'], ['『', '』'], ['《', '》'], ['“', '”'], ['‘', '’'],
  ['"', '"'], ["'", "'"], ['`', '`'], ['*', '*'], ['_', '_'], ['~', '~'],
])
const closers = new Set(pairs.values())

function inCode(state: EditorState, pos: number) {
  for (let node = syntaxTree(state).resolveInner(pos, -1); node.parent; node = node.parent) {
    if (node.name === 'CodeText' || node.name === 'CodeBlock' || node.name === 'FencedCode') return true
    if (node.name === 'InlineCode' && pos < node.to) return true
  }
  return false
}

export function pairInput(state: EditorState, key: string) {
  if (state.readOnly || state.selection.ranges.length !== 1 || key.length !== 1) return null
  const close = pairs.get(key)
  if (!close && !closers.has(key) && key !== ' ') return null
  const { from, to, anchor, head, empty } = state.selection.main
  const left = state.sliceDoc(Math.max(0, from - 2), from)
  const right = state.sliceDoc(to, to + 2)
  const prev = left.at(-1)
  const next = right[0]
  const format = '*_~'.includes(key)
  if ((format || key === ' ') && inCode(state, from)) return null
  if (!empty) {
    if (!close) return null
    const open = key === '~' ? '~~' : key
    return state.update({
      changes: [{ from, insert: open }, { from: to, insert: close.repeat(open.length) }],
      selection: { anchor: anchor + open.length, head: head + open.length },
      userEvent: 'input.type', scrollIntoView: true,
    })
  }
  const insert = (text: string, advance: number, replace = 0) => state.update({
    changes: { from, to: from + replace, insert: text },
    selection: { anchor: from + advance }, userEvent: 'input.type', scrollIntoView: true,
  })
  if (key === ' ') {
    // 行首星号加空格是列表，移除刚补上的右星号。
    if (prev === '*' && next === '*' && /^\s*(?:>\s*)*\*$/.test(state.sliceDoc(state.doc.lineAt(from).from, from)))
      return insert(' ', 1, 1)
    return null
  }
  if (prev === '\\' && left !== '\\\\') return null
  // 闭合粗体时光标也会经过两个星号之间，此时应越过第二个标记。
  if ((key === '*' || key === '_') && prev === key && next === key && left !== key + key &&
      syntaxTree(state).resolveInner(from, -1).name !== 'EmphasisMark')
    return insert(key + key, 1)
  if (key === next && closers.has(key))
    return state.update({ selection: { anchor: from + 1 }, scrollIntoView: true })
  if (!close || (next && !closers.has(next) && !/[\s.,!?;:，。！？；：、]/.test(next))) return null
  if ((key === "'" || key === '_' || key === '*') && prev && /[a-zA-Z0-9]/.test(prev)) return null
  if (key === '~') return prev === '~' && left !== '~~' ? insert('~~~', 1) : null
  if (key === '`' && left === '``') return null
  return insert(key + close, 1)
}

export const deletePair: StateCommand = ({ state, dispatch }) => {
  const { empty, head } = state.selection.main
  if (!empty || !head || state.readOnly || state.selection.ranges.length !== 1) return false
  const before = state.sliceDoc(head - 1, head)
  if (pairs.get(before) !== state.sliceDoc(head, head + 1)) return false
  const node = syntaxTree(state).resolveInner(head, -1)
  // 行首的空删除线暂时会被解析为代码围栏。
  const emptyStrike = before === '~' && node.name === 'CodeMark' &&
    node.from === head - 2 && node.to === head + 2 && state.doc.lineAt(head).to === node.to
  if (!emptyStrike) {
    if ('*_~'.includes(before) && inCode(state, head)) return false
    if (node.name.endsWith('Mark') && node.from < head && head < node.to) return false
  }
  dispatch(state.update({
    changes: { from: head - 1, to: head + 1 }, selection: { anchor: head - 1 },
    userEvent: 'delete.backward', scrollIntoView: true,
  }))
  return true
}

export const pairHandler = EditorView.inputHandler.of((view, from, to, text) => {
  const selection = view.state.selection.main
  if (view.compositionStarted || from !== selection.from || to !== selection.to) return false
  const transaction = pairInput(view.state, text)
  if (!transaction) return false
  view.dispatch(transaction)
  return true
})
