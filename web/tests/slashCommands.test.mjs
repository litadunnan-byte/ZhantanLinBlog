import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorState } from '@codemirror/state'
import { markdown } from '@codemirror/lang-markdown'
import { slashSource } from '../src/lib/slashCommands.ts'

function query(doc, pos = doc.length, readonly = false) {
  const state = EditorState.create({ doc, selection: { anchor: pos },
    extensions: [markdown(), EditorState.readOnly.of(readonly)] })
  return slashSource({ state, pos })
}

for (const doc of ['https://example.org/', '/usr/bin', '普通正文/', '    /code', '~~~js\n/code', '/unknown']) {
  test('保留原文 ' + doc, () => assert.equal(query(doc), null))
}

test('只读和行中不弹出', () => {
  assert.equal(query('/', 1, true), null)
  assert.equal(query('/hello', 1), null)
})
test('中文搜索、英文缩写与缩进位置', () => {
  assert.equal(query('/标题').options.length, 6)
  assert.equal(query('/任务').options[0].label, '任务列表')
  assert.equal(query('/H3').options[0].label, '三级标题')
  assert.equal(query('上文\n  /todo').from, 5)
})