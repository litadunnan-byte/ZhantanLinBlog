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

test('Mermaid 图表命令插入可直接替换的流程图示例', () => {
  const doc = '/mermaid'
  const result = query(doc)
  const item = result.options[0]
  assert.equal(query('/图表').options[0], item)
  let change
  item.apply({ state: EditorState.create({ doc }), dispatch: spec => { change = spec } }, item, 0, doc.length)
  const { insert } = change.changes
  const { anchor, head } = change.selection
  assert.equal(insert.slice(0, anchor), '```mermaid\n')
  assert.match(insert.slice(anchor, head), /^flowchart LR/)
  assert.equal(insert.slice(head), '\n```\n')
  assert.equal(query('~~~mermaid\n/mermaid'), null)
})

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
