import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { markdown } from '@codemirror/lang-markdown'
import { toggleEmphasis } from '../src/lib/markdownShortcuts.ts'

function toggle(doc, anchor, head, marker, readonly = false) {
  let state = EditorState.create({ doc, selection: { anchor, head },
    extensions: [markdown(), EditorState.readOnly.of(readonly)] })
  toggleEmphasis(marker)({ state, dispatch: tr => { state = tr.state } })
  const cursor = state.selection.main
  return [state.doc.toString(), cursor.anchor, cursor.head]
}

for (const marker of ['*', '**']) {
  const size = marker.length
  test(marker + ' 空选区插入和取消', () => {
    const result = toggle('甲乙', 1, 1, marker)
    assert.deepEqual(result, ['甲' + marker.repeat(2) + '乙', 1 + size, 1 + size])
    assert.deepEqual(toggle(...result, marker), ['甲乙', 1, 1])
  })
  test(marker + ' 反向选区保持方向并可再次取消', () => {
    const result = toggle('甲乙丙', 3, 1, marker)
    assert.deepEqual(result, ['甲' + marker + '乙丙' + marker, 3 + size, 1 + size])
    assert.deepEqual(toggle(...result, marker), ['甲乙丙', 3, 1])
  })
  test(marker + ' 只读状态保持原文', () => {
    assert.deepEqual(toggle('只读', 0, 2, marker, true), ['只读', 0, 2])
  })
}

test('嵌套格式只移除指定层', () => {
  assert.deepEqual(toggle('**外 *内文* 外**', 6, 6, '*'), ['**外 内文 外**', 5, 5])
  assert.deepEqual(toggle('**外 *内文* 外**', 6, 6, '**'), ['外 *内文* 外', 4, 4])
})

test('选中含定界符的整段时移除粗体', () => {
  assert.deepEqual(toggle('**加粗**', 0, 6, '**'), ['加粗', 0, 2])
})