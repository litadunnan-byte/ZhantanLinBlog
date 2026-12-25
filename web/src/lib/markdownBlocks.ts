import type { StateCommand } from '@codemirror/state'
import { syntaxTree } from '@codemirror/language'

export function wrapSelection(kind: 'footnote' | 'tip' | 'info' | 'warning' | 'danger' | 'details'): StateCommand {
  return ({ state, dispatch }) => {
    const { from, to, empty } = state.selection.main
    if (state.readOnly || empty || state.selection.ranges.length !== 1) return false
    const text = state.sliceDoc(from, to)
    const footnote = kind === 'footnote'
    const prefix = footnote ? '^[' : (from > state.doc.lineAt(from).from ? '\n\n' : '') +
      '::: ' + (kind === 'details' ? 'details 展开查看' : kind) + '\n'
    const suffix = footnote ? ']' : '\n:::' + (to < state.doc.lineAt(to).to ? '\n\n' : '')
    const anchor = from + prefix.length
    dispatch(state.update({
      changes: { from, to, insert: prefix + text + suffix },
      selection: footnote ? { anchor: anchor + text.length + suffix.length } : { anchor, head: anchor + text.length },
      userEvent: 'input.format', scrollIntoView: true,
    }))
    return true
  }
}

export const toggleCodeBlock: StateCommand = ({ state, dispatch }) => {
  if (state.readOnly || state.selection.ranges.length !== 1) return false
  const { doc } = state
  const range = state.selection.main
  const first = doc.lineAt(range.from)
  const from = range.empty ? first.from : range.from
  const trailingBreak = !range.empty && range.to === doc.lineAt(range.to).from
  const to = range.empty ? first.to : range.to - Number(trailingBreak)
  let node = syntaxTree(state).resolveInner(from, 1)
  while (node.parent && node.name !== 'FencedCode') node = node.parent
  let start = from, end = to, insert: string, shift: number
  if (node.name === 'FencedCode' && to <= node.to) {
    const [open, close] = node.getChildren('CodeMark')
    if (!open || !close || node.parent?.name !== 'Document') return false
    start = doc.lineAt(open.from).from
    end = doc.lineAt(close.to).to
    const content = doc.lineAt(open.from).to + 1
    insert = state.sliceDoc(content, Math.max(content, doc.lineAt(close.from).from - 1))
    shift = start - content
  } else {
    const text = state.sliceDoc(from, to)
    // 围栏必须长于正文里的反引号串，避免示例代码提前闭合。
    const length = (text.match(/`+/g) ?? []).reduce((n, run) => Math.max(n, run.length + 1), 3)
    const fence = '`'.repeat(length)
    const prefix = (from === first.from ? '' : '\n') + fence + '\n'
    const suffix = '\n' + fence + (to === doc.lineAt(to).to ? '' : '\n')
    insert = prefix + text + suffix
    shift = prefix.length
  }
  const map = (pos: number) => Math.max(start, Math.min(start + insert.length, Math.min(pos, to) + shift))
  dispatch(state.update({
    changes: { from: start, to: end, insert },
    selection: { anchor: map(range.anchor), head: map(range.head) },
    userEvent: 'input.format', scrollIntoView: true,
  }))
  return true
}

type Block = 'bullet' | 'ordered' | 'task' | 'quote' | number

export function formatBlock(kind: Block): StateCommand {
  return ({ state, dispatch }) => {
    if (state.readOnly) return false
    const { doc } = state
    const numbers = new Set<number>()
    for (const { from, to } of state.selection.ranges) {
      const last = doc.lineAt(Math.max(from, to - 1)).number
      for (let i = doc.lineAt(from).number; i <= last; i++) numbers.add(i)
    }
    const lines = [...numbers].map(n => doc.line(n)).filter(line => numbers.size === 1 || line.text.trim())
    if (!lines.length) return false
    const prefixes = lines.map(line => {
      const indent = line.text.match(/^[ \t]*/)![0]
      const content = line.text.slice(indent.length)
      const from = line.from + indent.length
      if (typeof kind === 'number') {
        const old = /^#{1,6}(?:[ \t]+|$)/.exec(content)?.[0] ?? ''
        const insert = kind ? '#'.repeat(kind) + ' ' : ''
        return { from, old, insert, same: old === insert }
      }
      if (kind === 'quote') {
        const old = /^> ?/.exec(content)?.[0] ?? ''
        return { from, old, insert: '> ', same: !!old }
      }
      const old = /^(?:[-+*]|\d+[.)])[ \t]+(?:\[[ xX]\](?:[ \t]+|$))?/.exec(content)?.[0] ?? ''
      const current = !old ? null : old.includes('[') ? 'task' : /^\d/.test(old) ? 'ordered' : 'bullet'
      return { from, old, insert: kind === 'task' ? '- [ ] ' : '- ', same: current === kind }
    })
    const remove = prefixes.every(p => p.same) && typeof kind !== 'number'
    const changes = prefixes.map(({ from, old, insert, same }, i) => ({
      from, to: from + old.length,
      insert: remove ? '' : kind === 'ordered' ? (i + 1) + '. ' : same ? old : insert,
    }))
    const edit = state.changes(changes)
    const { main, ranges } = state.selection
    const selection = ranges.length === 1 && main.empty
      ? { anchor: edit.mapPos(Math.max(main.head, changes[0].to), 1) } : undefined
    dispatch(state.update({ changes: edit, selection, userEvent: 'input.format', scrollIntoView: true }))
    return true
  }
}

const insertMedia = (image: boolean): StateCommand => ({ state, dispatch }) => {
  if (state.readOnly || state.selection.ranges.length !== 1) return false
  const { from, to } = state.selection.main
  const text = state.sliceDoc(from, to)
  const prefix = image ? '![' + (text.replace(/[\[\]\\]/g, '\\$&').replace(/\n/g, ' ') || '图片说明') : '[' + (text || '链接文字')
  const anchor = from + prefix.length + 2
  dispatch(state.update({
    changes: { from, to, insert: prefix + '](https://)' },
    selection: { anchor, head: anchor + 8 }, userEvent: 'input.format', scrollIntoView: true,
  }))
  return true
}
export const insertLink = insertMedia(false)
export const insertImage = insertMedia(true)
