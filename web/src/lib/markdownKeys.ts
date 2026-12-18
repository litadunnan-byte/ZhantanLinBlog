import { syntaxTree } from '@codemirror/language'
import { insertNewlineContinueMarkupCommand, deleteMarkupBackward } from '@codemirror/lang-markdown'
import type { StateCommand, ChangeSpec } from '@codemirror/state'
import type { KeyBinding } from '@codemirror/view'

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

export const markdownKeys: KeyBinding[] = [
  { key: 'Enter', run: enterMarkdown },
  { key: 'Backspace', run: deleteMarkupBackward },
  { key: 'Tab', run: indentList(false), shift: indentList(true) },
]
