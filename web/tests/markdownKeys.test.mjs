import { test } from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { history, undo, redo } from '@codemirror/commands'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'
import { enterMarkdown, indentList } from '../src/lib/markdownKeys.ts'

function editor(doc, anchor = doc.length, head = anchor) {
  let state = EditorState.create({ doc, selection: { anchor, head }, extensions: [markdown({ extensions: GFM }), history()] })
  return command => {
    command({ state, dispatch: tr => { state = tr.state } })
    return state.doc.toString()
  }
}

for (const [source, expected] of [
  ['- 内容', '- 内容\n- '],
  ['9. 内容', '9. 内容\n10. '],
  ['- [x] 完成', '- [x] 完成\n- [ ] '],
  ['1. [X] 完成', '1. [X] 完成\n2. [ ] '],
  ['1. [x] a\n2. [ ] ', '1. [x] a\n'],
  ['> 引用', '> 引用\n> '],
  ['> 引用\n> ', '> 引用\n'],
  ['> > ', '> '],
  ['- 内容\n- ', '- 内容\n'],
  ['- 内容\n  - 子项\n  - ', '- 内容\n  - 子项\n- '],
  ['- [ ] ', ''],
  ['> - 内容\n> - ', '> - 内容\n> '],
  ['~~~\n- code', '~~~\n- code'],
  ['~~~\n> ', '~~~\n> '],
]) test('Enter ' + JSON.stringify(source), () => assert.equal(editor(source)(enterMarkdown), expected))

test('插入有序列表项后更新后续编号', () => {
  assert.equal(editor('1. a\n2. b', 4)(enterMarkdown), '1. a\n2. \n3. b')
})

test('连续回车先续写编号任务，再退出空项', () => {
  const run = editor('9. [x] 已完成')
  assert.equal(run(enterMarkdown), '9. [x] 已完成\n10. [ ] ')
  assert.equal(run(enterMarkdown), '9. [x] 已完成\n')
})

test('嵌套列表逐层退出，不丢失已有内容', () => {
  const run = editor('> - 父项\n>   - 子项')
  assert.equal(run(enterMarkdown), '> - 父项\n>   - 子项\n>   - ')
  assert.equal(run(enterMarkdown), '> - 父项\n>   - 子项\n> - ')
  assert.equal(run(enterMarkdown), '> - 父项\n>   - 子项\n> ')
  assert.equal(run(enterMarkdown), '> - 父项\n>   - 子项\n')
})

test('空白行可以连续缩进和退格', () => {
  const run = editor('')
  assert.equal(run(indentList(false)), '  ')
  assert.equal(run(indentList(false)), '    ')
  assert.equal(run(indentList(true)), '  ')
  assert.equal(run(indentList(true)), '')
})

for (const [parent, indent] of [['- a', '  '], ['10. a', '    '], ['- [ ] a', '  ']]) {
  test(parent + ' 后的空行最多缩进一个列表层级', () => {
    const run = editor(parent + '\n')
    assert.equal(run(indentList(false)), parent + '\n' + indent)
    assert.equal(run(indentList(false)), parent + '\n' + indent)
    assert.equal(run(indentList(true)), parent + '\n')
  })
}

test('整组缩进可一次撤销和重做', () => {
  const original = '- a\n- b\n  - c'
  const run = editor(original, 7)
  const nested = run(indentList(false))
  assert.equal(run(undo), original)
  assert.equal(run(redo), nested)
})

for (const [source, anchor, head, expected] of [
  ['- a\n- b\n  - c', 7, 7, '- a\n  - b\n    - c'],
  ['1. a\n2. b', 9, 9, '1. a\n   2. b'],
  ['10. a\n11. b', 11, 11, '10. a\n    11. b'],
  ['> - a\n> - b', 11, 11, '> - a\n>   - b'],
  ['- a\n- b\n- c\n- d', 4, 12, '- a\n  - b\n  - c\n- d'],
  ['~~~\n- code', 10, 10, '~~~\n- code'],
]) test('Tab / Shift+Tab ' + JSON.stringify(source), () => {
  const run = editor(source, anchor, head)
  assert.equal(run(indentList(false)), expected)
  assert.equal(run(indentList(true)), source)
})
