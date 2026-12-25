import test from 'node:test'
import assert from 'node:assert/strict'
import { GFM, parser } from '@lezer/markdown'
import MarkdownIt from 'markdown-it'
import { separateTableText, tableBoundary } from '../src/lib/tableBoundary.ts'

const live = parser.configure([GFM, tableBoundary])
const reader = new MarkdownIt().use(separateTableText)
for (const header of ['| A | B |\n| --- | --- |', 'A | B\n--- | ---']) {
  for (const tail of ['紧接的正文', '含有 \\| 的段落', '==高亮==']) {
    test('表格与正文分离 ' + header.split('\n')[0] + ' ' + tail, () => {
      const table = header + '\n| 1 | 2 |\n3 | 4'
      const doc = table + '\n' + tail
      const node = live.parse(doc).topNode.firstChild
      assert.equal(node.to, table.length)
      assert.equal(node.getChildren('TableRow').length, 2)
      assert.equal(node.nextSibling.name, 'Paragraph')
      assert.match(reader.render(doc), /<\/table>\n<p>/)
    })
  }
}
