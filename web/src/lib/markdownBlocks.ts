import type { StateCommand } from '@codemirror/state'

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

export const insertLink: StateCommand = ({ state, dispatch }) => {
  if (state.readOnly || state.selection.ranges.length !== 1) return false
  const { from, to } = state.selection.main
  const label = state.sliceDoc(from, to) || '链接文字'
  const anchor = from + label.length + 3
  dispatch(state.update({
    changes: { from, to, insert: '[' + label + '](https://)' },
    selection: { anchor, head: anchor + 8 }, userEvent: 'input.format', scrollIntoView: true,
  }))
  return true
}
