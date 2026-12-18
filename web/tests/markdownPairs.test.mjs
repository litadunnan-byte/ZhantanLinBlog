import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'
import { pairInput, deletePair } from '../src/lib/markdownPairs.ts'

function type(keys, doc = '', anchor = doc.length, head = anchor) {
  let state = EditorState.create({ doc, selection: { anchor, head }, extensions: [markdown({ extensions: GFM })] })
  for (const key of keys) {
    const tr = pairInput(state, key) ?? state.update(state.replaceSelection(key))
    state = tr.state
  }
  return state
}

for (const [keys, result] of [
  ['(', '()'], ['【', '【】'], ['《', '《》'], ['“', '“”'], ['{', '{}'],
  ['[[', '[[]]'], ['*', '**'], ['**', '****'], ['~~', '~~~~'],
  ['* ', '* '], ['- [ ] 任务', '- [ ] 任务'], ["don't", "don't"], ['snake_case','snake_case'],
  ['\\[', '\\['], ['```', '```'], ['`a*b`', '`a*b`'],
  ['**bold**', '**bold**'], ['__bold__', '__bold__'], ['~~删除~~', '~~删除~~'],
  ['[[笔记]]', '[[笔记]]'], ['(内容)', '(内容)'], ['“示例”', '“示例”'],
]) test('连续输入 ' + keys, () => assert.equal(type(keys).doc.toString(), result))

test('反向跨行选区连续包裹后保持选中', () => {
  const state = type('**', '甲\n乙', 3, 0)
  assert.equal(state.doc.toString(), '**甲\n乙**')
  assert.equal(state.selection.main.anchor, 5)
  assert.equal(state.selection.main.head, 2)
})
for (const [keys, inner] of [['[[', '[]'], ['**', '**'], ['~~', '~~']]) test(keys + ' 逐层删除', () => {
  let state = type(keys)
  for (const expected of [inner, '']) {
    assert(deletePair({ state, dispatch: tr => { state = tr.state } }))
    assert.equal(state.doc.toString(), expected)
  }
})
test('多字符粘贴不做补全', () => assert.equal(pairInput(type(''), '[[abc'), null))
