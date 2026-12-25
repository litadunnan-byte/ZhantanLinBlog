import { autocompletion, completionKeymap, completionStatus, pickedCompletion, type Completion } from '@codemirror/autocomplete'
import { isolateHistory } from '@codemirror/commands'
import { syntaxTree } from '@codemirror/language'
import type { EditorState, StateCommand } from '@codemirror/state'
import { keymap, type EditorView } from '@codemirror/view'

type Entry = { label: string, keyword: string, before: string, after?: string, placeholder?: string }

const table = {
  label: '插入表格', keyword: 'table', before: '| ', placeholder: '列一',
  after: ' | 列二 | 列三 |\n| --- | --- | --- |\n|  |  |  |\n|  |  |  |\n\n',
}

export const insertTable: StateCommand = ({ state, dispatch }) => {
  if (state.readOnly || state.selection.ranges.length !== 1) return false
  const line = state.doc.lineAt(state.selection.main.to)
  const from = line.text.trim() ? line.to : line.from
  const prefix = line.text.trim() ? '\n\n' : ''
  const anchor = from + prefix.length + table.before.length
  dispatch(state.update({
    changes: { from, to: line.to, insert: prefix + table.before + table.placeholder + table.after },
    selection: { anchor, head: anchor + table.placeholder.length },
    annotations: isolateHistory.of('full'), userEvent: 'input.format', scrollIntoView: true,
  }))
  return true
}

const entries: Entry[] = [
  ...['一', '二', '三', '四', '五', '六'].map((number, i) => ({
    label: number + '级标题', keyword: 'h' + (i + 1), before: '#'.repeat(i + 1) + ' ',
  })),
  { label: '无序列表', keyword: 'list', before: '- ' },
  { label: '有序列表', keyword: 'ordered', before: '1. ' },
  { label: '任务列表', keyword: 'todo', before: '- [ ] ' },
  { label: '引用', keyword: 'quote', before: '> ' },
  table,
  { label: '高亮', keyword: 'mark', before: '==', placeholder: '重点', after: '==' },
  { label: '上标', keyword: 'sup', before: '^', placeholder: '2', after: '^' },
  { label: '下标', keyword: 'sub', before: '~', placeholder: '2', after: '~' },
  { label: '脚注', keyword: 'footnote', before: '^[', placeholder: '脚注内容', after: ']' },
  { label: '提示块', keyword: 'tip', before: '::: tip\n', placeholder: '提示内容', after: '\n:::\n' },
  { label: '信息块', keyword: 'info', before: '::: info\n', placeholder: '信息内容', after: '\n:::\n' },
  { label: '警告块', keyword: 'warning', before: '::: warning\n', placeholder: '警告内容', after: '\n:::\n' },
  { label: '危险块', keyword: 'danger', before: '::: danger\n', placeholder: '危险提示', after: '\n:::\n' },
  { label: '折叠内容', keyword: 'details', before: '::: details ', placeholder: '展开查看', after: '\n折叠内容\n:::\n' },
  { label: 'Mermaid 图表', keyword: 'mermaid', before: '```mermaid\n', placeholder: 'flowchart LR\n  A[开始] --> B[结束]', after: '\n```\n' },
  { label: '行内公式', keyword: 'math', before: '$', placeholder: 'x^2', after: '$' },
  { label: '块级公式', keyword: 'formula', before: '$$\n', placeholder: 'x^2', after: '\n$$\n' },
  { label: '代码块', keyword: 'code', before: '```\n', after: '\n```' },
  { label: '行内代码', keyword: 'inline', before: '`', after: '`' },
  { label: '双链', keyword: 'wiki', before: '[[', after: ']]' },
  { label: '插入链接', keyword: 'link', before: '[', placeholder: '链接文字', after: '](https://)' },
  { label: '插入外链图片', keyword: 'image', before: '![图片说明](', placeholder: 'https://', after: ')' },
  { label: '分隔线', keyword: 'hr', before: '---\n' },
]

const options: Completion[] = entries.map(({ label, keyword, before, after = '', placeholder = '' }) => ({
  label, detail: '/' + keyword,
  apply(view, completion, from, to) {
    if (view.state.readOnly || view.compositionStarted) return
    const anchor = from + before.length
    view.dispatch({
      changes: { from, to, insert: before + placeholder + after },
      selection: { anchor, head: anchor + placeholder.length },
      annotations: [pickedCompletion.of(completion), isolateHistory.of('full')],
      userEvent: 'input.complete', scrollIntoView: true,
    })
  },
}))

export function slashSource({ state, pos }: { state: EditorState, pos: number }) {
  const selection = state.selection
  if (state.readOnly || selection.ranges.length !== 1 || !selection.main.empty) return null
  const line = state.doc.lineAt(pos)
  if (pos !== line.to || line.length > 40) return null
  const match = /^( {0,3})\/([^\s/]*)$/.exec(line.text)
  if (!match) return null
  for (let node = syntaxTree(state).resolveInner(pos, -1); node.parent; node = node.parent) {
    if (node.name === 'FencedCode' || node.name === 'CodeBlock') return null
  }
  const query = match[2].toLowerCase()
  const matches = options.filter(item => item.label.includes(query) || item.detail?.startsWith('/' + query))
  return matches.length ? { from: line.from + match[1].length, options: matches, filter: false as const } : null
}

// 快速输入后立即回车时，补全菜单可能还在等待下一轮查询。
function acceptPending(view: EditorView) {
  if (view.compositionStarted || completionStatus(view.state) !== 'pending') return false
  const pos = view.state.selection.main.head
  const result = slashSource({ state: view.state, pos })
  if (!result || result.options.length !== 1) return false
  const item = result.options[0]
  if (typeof item.apply !== 'function') return false
  item.apply(view, item, result.from, pos)
  return true
}

export const slashCommands = [
  autocompletion({
    override: [slashSource], icons: false, defaultKeymap: false,
    activateOnTypingDelay: 0, interactionDelay: 0,
  }),
  keymap.of([
    { key: 'Enter', run: acceptPending },
    ...completionKeymap.filter(binding => binding.key && ['Escape', 'ArrowDown', 'ArrowUp', 'Enter'].includes(binding.key)),
  ]),
]
