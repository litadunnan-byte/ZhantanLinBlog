import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'
import { formatBlock, insertLink } from '../src/lib/markdownBlocks.ts'
import { toggleEmphasis } from '../src/lib/markdownShortcuts.ts'

function apply(command, doc, anchor = 0, head = doc.length) {
  let state = EditorState.create({ doc, selection: { anchor, head }, extensions: [markdown({ extensions: GFM })] })
  command({ state, dispatch: tr => { state = tr.state } })
  return state
}

for (const [kind, prefix] of [['bullet', '- '], ['task', '- [ ] '], ['ordered', '1. '], ['quote', '> '], [3, '### ']]) {
  test('空行插入 ' + prefix, () => {
    const state = apply(formatBlock(kind), '')
    assert.equal(state.doc.toString(), prefix)
    assert.equal(state.selection.main.head, prefix.length)
  })
}
test('切换列表类型后光标落在正文开头', () => {
  const state = apply(formatBlock('task'), '- first', 0, 0)
  assert.equal(state.selection.main.head, 6)
})
test('混合选区保留已有勾选、缩进和空行', () => {
  assert.equal(apply(formatBlock('task'), '- [x] a\n  - b\n\nc').doc.toString(), '- [x] a\n  - [ ] b\n\n- [ ] c')
})
test('链接保留选区文字并选中地址', () => {
  const state = apply(insertLink, '示例')
  assert.equal(state.doc.toString(), '[示例](https://)')
  assert.equal(state.sliceDoc(state.selection.main.from, state.selection.main.to), 'https://')
})
for (const marker of ['~~', '`']) test('切换标记 ' + marker, () => {
  const formatted = apply(toggleEmphasis(marker), '示例')
  assert.equal(formatted.doc.toString(), marker + '示例' + marker)
  assert.equal(apply(toggleEmphasis(marker), formatted.doc.toString()).doc.toString(), '示例')
})