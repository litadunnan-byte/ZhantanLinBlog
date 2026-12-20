import { syntaxTree } from '@codemirror/language'
import { insertNewlineContinueMarkupCommand, deleteMarkupBackward } from '@codemirror/lang-markdown'
import type { StateCommand, ChangeSpec } from '@codemirror/state'
import type { KeyBinding } from '@codemirror/view'
import type { SyntaxNode } from '@lezer/common'

const continueMarkup = insertNewlineContinueMarkupCommand({ nonTightLists: false })

export const enterMarkdown: StateCommand = target => {
  const { state, dispatch } = target
  if (state.readOnly) return false
  const cursor = state.selection.main
  if (cursor.empty && state.selection.ranges.length === 1) {
    const line = state.doc.lineAt(cursor.head)
    // CodeMirror 仅自动续写无序任务。先让它处理编号和层级，再补未选中的任务框。
    const task = /^(?:[ \t]*> ?)* *\d+[.)] +\[[xX ]\](?: +|$)/.exec(line.text)
    if (task && cursor.head === line.to) {
      const start = line.from + task[0].indexOf('[')
      if (syntaxTree(state).resolveInner(start, 1).name === 'TaskMarker') {
        const empty = task[0].length === line.length
        const base = empty ? state.update({ changes: { from: start, to: line.to } }) : null
        return continueMarkup({
          state: base?.state ?? state,
          dispatch(tr) {
            const pos = tr.newSelection.main.head
            const changes = base ? base.changes.compose(tr.changes)
              : tr.changes.compose(tr.state.changes({ from: pos, insert: '[ ] ' }))
            dispatch(state.update({
              changes, selection: { anchor: empty ? pos : pos + 4 },
              scrollIntoView: true, userEvent: 'input'
            }))
          },
        })
      }
    }
    const quote = />[ \t]*$/.exec(line.text)
    if (quote && cursor.head === line.to) {
      const from = line.from + quote.index
      if (syntaxTree(state).resolveInner(from, 1).name === 'QuoteMark') {
        dispatch(state.update({ changes: { from, to: line.to }, userEvent: 'input' }))
        return true
      }
    }
  }
  return continueMarkup(target)
}

// 使用语法树定位列表，避免把代码块中的数字、短横线当作列表。
export function indentList(outdent: boolean): StateCommand {
  return ({ state, dispatch }) => {
    if (state.readOnly || state.selection.ranges.length !== 1) return false
    const { doc } = state
    const { from, to } = state.selection.main
    const first = doc.lineAt(from)
    if (from === to && !first.text.trim()) {
      const previous = first.number > 1 ? doc.line(first.number - 1) : null
      const list = previous && /^( *)([-+*]|\d+[.)]) +/.exec(previous.text)
      const parent = list && syntaxTree(state).resolveInner(previous.from + list[1].length, 1).name === 'ListMark'
        ? list : null
      const size = first.length
      const step = parent ? parent[0].length - parent[1].length : 2
      const next = outdent ? Math.max(0, size - step)
        : parent ? Math.min(size + step, parent[0].length) : size + step
      if (!outdent && next <= size) return true
      dispatch(state.update({
        changes: { from: first.from, to: first.to, insert: ' '.repeat(next) },
        selection: { anchor: first.from + next }, userEvent: 'input.indent', scrollIntoView: true,
      }))
      return true
    }
    const prefix = /^((?:[ \t]*> ?)*)( *)(?:[-+*]|\d+[.)])(?:\s|$)/.exec(first.text)
    if (!prefix) return false
    const start = first.from + prefix[1].length + prefix[2].length
    const marker = syntaxTree(state).resolveInner(start, 1)
    if (marker.name !== 'ListMark') return false
    const item = marker.parent!
    const parent = item.parent?.parent
    const previous = item.prevSibling
    let width = 2
    if (outdent) {
      if (!prefix[2].length) return true
      width = parent?.name === 'ListItem'
        ? start - first.from - (parent.from - doc.lineAt(parent.from).from)
        : prefix[2].length
    } else {
      if (previous?.name === 'ListItem') {
        const text = doc.lineAt(previous.from)
        const label = /^(?:[-+*]|\d+[.)]) +/.exec(text.text.slice(previous.from - text.from))
        width = label?.[0].length ?? width
      } else {
        // 首项没有上级兄弟，累计四格缩进会让 Markdown 把它解释为代码。
        if (prefix[2].length > 0) return true
      }
    }
    // 单行操作保留子列表相对层级，选区末尾落在下一行行首时不处理该行。
    const end = from === to ? item.to : to
    const last = doc.lineAt(Math.max(from, end - 1))
    const changes: ChangeSpec[] = []
    for (let i = first.number; i <= last.number; i++) {
      const line = doc.line(i)
      if (!line.text.trim() || !line.text.startsWith(prefix[1])) continue
      const pos = line.from + prefix[1].length
      const spaces = /^ */.exec(line.text.slice(prefix[1].length))![0].length
      if (outdent) changes.push({ from: pos, to: pos + Math.min(spaces, Math.max(1, width)) })
      else changes.push({ from: pos, insert: ' '.repeat(width) })
    }
    dispatch(state.update({ changes, scrollIntoView: true, userEvent: 'input.indent' }))
    return true
  }
}

export function tableCells(row: SyntaxNode, doc: import('@codemirror/state').Text) {
  const cells = []
  const boundaries = row.getChildren('TableDelimiter').map(mark => mark.from)
  if (boundaries[0] !== row.from) boundaries.unshift(row.from - 1)
  if (boundaries.at(-1) !== row.to - 1) boundaries.push(row.to)
  for (let i = 1; i < boundaries.length; i++) {
    const start = boundaries[i - 1] + 1
    const end = boundaries[i]
    const text = doc.sliceString(start, end)
    const value = text.trim()
    const anchor = start + (value ? text.indexOf(value) : Math.floor(text.length / 2))
    cells.push({ start, end, anchor, head: anchor + value.length })
  }
  return cells
}

export function tableTab(backward: boolean): StateCommand {
  return ({ state, dispatch }) => {
    if (state.readOnly || state.selection.ranges.length !== 1) return false
    const { from, to } = state.selection.main
    let row: SyntaxNode | null = syntaxTree(state).resolveInner(from, 1)
    if (row.name === 'Document') row = syntaxTree(state).resolveInner(from, -1)
    while (row && row.name !== 'TableRow' && row.name !== 'TableHeader') row = row.parent
    if (!row || row.parent?.parent?.name !== 'Document') return false
    const cells = tableCells(row, state.doc)
    const index = cells.findIndex(c => from >= c.start && to <= c.end)
    if (index < 0) return false
    let target = cells[index + (backward ? -1 : 1)]
    if (!target) {
      let sibling = backward ? row.prevSibling : row.nextSibling
      if (sibling?.name === 'TableDelimiter') sibling = backward ? sibling.prevSibling : sibling.nextSibling
      if (sibling) {
        const next = tableCells(sibling, state.doc)
        target = next[backward ? next.length - 1 : 0]
      } else if (!backward) {
        const columns = tableCells(row.parent.firstChild!, state.doc).length
        dispatch(state.update({ changes: { from: row.to, insert: '\n|' + '  |'.repeat(columns) },
          selection: { anchor: row.to + 3 }, userEvent: 'input.table', scrollIntoView: true }))
        return true
      }
    }
    if (target) dispatch(state.update({ selection: target, scrollIntoView: true }))
    return true
  }
}

export const markdownKeys: KeyBinding[] = [
  { key: 'Tab', run: tableTab(false), shift: tableTab(true) },
  { key: 'Enter', run: enterMarkdown },
  { key: 'Backspace', run: deleteMarkupBackward },
  { key: 'Tab', run: indentList(false), shift: indentList(true) },
]
