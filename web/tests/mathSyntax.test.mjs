import test from 'node:test'
import assert from 'node:assert/strict'
import { GFM, parser } from '@lezer/markdown'
import { mathSyntax } from '../src/lib/mathSyntax.ts'
import { EditorState } from '@codemirror/state'
import { slashSource } from '../src/lib/slashCommands.ts'

const markdown = parser.configure([GFM, mathSyntax])
function formulas(doc) {
  const matches = []
  markdown.parse(doc).iterate({ enter({ name, from, to }) {
    if (name === 'DisplayMath' || name === 'InlineMath') matches.push(doc.slice(from, to))
  } })
  return matches
}

test('行内公式与多行公式可相邻，公式内标记保留', () => {
  const block = '$$\n\\frac{a_1}{b_2}\n$$'
  assert.deepEqual(formulas('面积$S=\\pi r^2$。\n' + block + '\n正文'), ['$S=\\pi r^2$', block])
  assert.deepEqual(formulas('$$x^2$$\n下一段'), ['$$x^2$$'])
})
test('忽略金额、转义、代码与未闭合公式', () => {
  assert.deepEqual(formulas('$5 and $10\n\n\\$x$\n\n\u0060$a$\u0060\n\n~~~\n$$y$$\n~~~\n\n$$\nx'), [])
})
test('斜杠命令保留标题并增加两种公式', () => {
  for (const doc of ['/h1', '/h6', '/math', '/formula', '/行内公式', '/块级公式']) {
    const state = EditorState.create({ doc, selection: { anchor: doc.length } })
    assert.equal(slashSource({ state, pos: doc.length }).options.length, 1)
  }
})
