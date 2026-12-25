import test from 'node:test'
import assert from 'node:assert/strict'
import { parser, GFM } from '@lezer/markdown'
import { inlineSyntax } from '../src/lib/inlineSyntax.ts'
import { mathSyntax } from '../src/lib/mathSyntax.ts'
import { slashSource } from '../src/lib/slashCommands.ts'
import { EditorState } from '@codemirror/state'
import { markdown as language } from '@codemirror/lang-markdown'
import { toggleEmphasis } from '../src/lib/markdownShortcuts.ts'
import { wrapSelection } from '../src/lib/markdownBlocks.ts'
import MarkdownIt from 'markdown-it'
import { markdownNotes } from '../src/lib/markdownNotes.ts'

test('选区高亮与上下标可重复切换', () => {
  for (const marker of ['==', '^', '~']) {
    let state = EditorState.create({ doc: 'test', selection: { anchor: 0, head: 4 },
      extensions: [language({ extensions: [GFM, inlineSyntax] })] })
    for (const expected of [marker + 'test' + marker, 'test']) {
      toggleEmphasis(marker)({ state, dispatch: tr => { state = tr.state } })
      assert.equal(state.doc.toString(), expected)
    }
  }
})

test('浮动工具栏只包装选中文本，块级格式与前后段落分开', () => {
  const state = EditorState.create({ doc: '前内容后', selection: { anchor: 1, head: 3 } })
  for (const kind of ['footnote', 'tip', 'info', 'warning', 'danger', 'details']) {
    wrapSelection(kind)({ state, dispatch: tr => {
      const expected = kind === 'footnote' ? '前^[内容]后'
        : '前\n\n::: ' + (kind === 'details' ? 'details 展开查看' : kind) + '\n内容\n:::\n\n后'
      assert.equal(tr.state.doc.toString(), expected)
      if (kind === 'footnote') {
        assert.ok(tr.state.selection.main.empty)
        assert.equal(tr.state.selection.main.head, expected.indexOf('后'))
      }
    } })
  }
})

const markdown = parser.configure([GFM, mathSyntax, inlineSyntax])
test('连续正文中的多处脚注与上标分别解析，文末保留全部脚注', () => {
  const source = '甲^[乙丙]丁^[戊己]庚辛x^2^'
  assert.deepEqual(formats(source), ['NoteMarker', 'NoteMarker', 'Superscript'])
  const html = new MarkdownIt().use(markdownNotes).render(source)
  assert.equal(html.match(/class="footnote-ref"/g)?.length, 2)
  assert.equal(html.match(/class="footnote-item"/g)?.length, 2)
  assert.match(html, /<sup>2<\/sup>/)
  assert.match(html, /footnote-item[^>]*>[^]*乙丙[^]*戊己/)
})
function formats(text) {
  const names = []
  markdown.parse(text).iterate({ enter({ name }) {
    if (['Highlight', 'Subscript', 'Superscript', 'Strikethrough', 'NoteMarker'].includes(name)) names.push(name)
  } })
  return names
}

test('高亮嵌套上下标，不干扰删除线和双链', () => {
  assert.deepEqual(formats('==H~2~O== x^2^ ~~删除~~ [[示例]]'), ['Highlight', 'Subscript', 'Superscript', 'Strikethrough'])
})

test('脚注引用与内联脚注可区分普通引用和定义', () => {
  assert.deepEqual(formats('[引用] [^id] ^[说明]\n\n[^id]: 内容'), ['NoteMarker', 'NoteMarker'])
})

test('代码、数学公式、转义和未闭合标记保留源码', () => {
  assert.deepEqual(formats('\u0060==code==\u0060 $x^2+y^2$ \\==test\\==\n\n~~~\n^[note]\n~~~\n\n==未结束'), [])
})

test('扩展语法命令可通过英文关键词查找', () => {
  for (const keyword of ['mark', 'sup', 'sub', 'footnote', 'tip', 'info', 'warning', 'danger', 'details']) {
    const doc = '/' + keyword
    const state = EditorState.create({ doc, selection: { anchor: doc.length } })
    assert.equal(slashSource({ state, pos: doc.length }).options[0].detail, doc)
  }
})
