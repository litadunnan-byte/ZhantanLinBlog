import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'
import { formatBlock, insertImage, insertLink, toggleCodeBlock } from '../src/lib/markdownBlocks.ts'
import { toggleEmphasis } from '../src/lib/markdownShortcuts.ts'

test('外链图片以选区作为说明并选中地址', () => {
  const state = apply(insertImage, '山[景]')
  assert.equal(state.doc.toString(), '![山\\[景\\]](https://)')
  const { from, to } = state.selection.main
  assert.equal(state.sliceDoc(from, to), 'https://')
  assert.equal(apply(insertImage, '').doc.toString(), '![图片说明](https://)')
})

function apply(command, doc, anchor = 0, head = doc.length) {
  let state = EditorState.create({ doc, selection: { anchor, head }, extensions: [markdown({ extensions: GFM })] })
  command({ state, dispatch: tr => { state = tr.state } })
  return state
}

test('空行插入代码块后光标置于围栏内', () => {
  const state = apply(toggleCodeBlock, '')
  assert.equal(state.doc.toString(), '```\n\n```')
  assert.equal(state.selection.main.head, 4)
})

test('行内选区独立成块，保留前后文字', () => {
  const state = apply(toggleCodeBlock, '前示例后', 3, 1)
  assert.equal(state.doc.toString(), '前\n```\n示例\n```\n后')
  assert.equal(state.selection.main.anchor, 8)
  assert.equal(state.selection.main.head, 6)
})

test('代码中已有围栏时加长外层，重复点击取消', () => {
  const source = '示例\n```\n结束'
  const state = apply(toggleCodeBlock, source)
  assert.equal(state.doc.toString(), '````\n' + source + '\n````')
  assert.equal(apply(toggleCodeBlock, state.doc.toString(), 5, 5 + source.length).doc.toString(), source)
})

test('选区以换行结束时下一段留在块外', () => {
  assert.equal(apply(toggleCodeBlock, 'a\nb', 0, 2).doc.toString(), '```\na\n```\nb')
})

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
