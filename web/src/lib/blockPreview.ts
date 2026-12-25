import { StateEffect, StateField, type EditorState, type Range } from '@codemirror/state'
import { Decoration, EditorView, WidgetType } from '@codemirror/view'
import { syntaxTree } from '@codemirror/language'
import DOMPurify from 'dompurify'
import { tableCells } from './markdownKeys'
import { applyImageWidth } from './imageWidth'
import { createMarkdown } from './createMarkdown'
import { drawDiagram } from './diagrams'
import { footnotes, FootnoteList } from './footnotePreview'
import type { SyntaxNode } from '@lezer/common'

const markdown = createMarkdown()
const focus = StateEffect.define<boolean>()

export function isDiagram(state: EditorState, node: SyntaxNode) {
  const info = node.getChild('CodeInfo')
  return !!info && /^mermaid(?:\s|$)/i.test(state.sliceDoc(info.from, info.to)) &&
    node.getChildren('CodeMark').length === 2
}

class DiagramPreview extends WidgetType {
  constructor(readonly source: string) { super() }
  eq(other: DiagramPreview) { return this.source === other.source }
  toDOM(view: EditorView) {
    const box = document.createElement('pre')
    box.className = 'diagram'
    box.title = '点击编辑 Mermaid 源码'
    box.onmousedown = event => {
      if (event.button !== 0) return
      event.preventDefault()
      const line = view.state.doc.lineAt(view.posAtDOM(box))
      // 首次点击时编辑器可能尚未聚焦，先在同一次事务中展开源码并定位。
      view.dispatch({ effects: focus.of(true), selection: { anchor: line.to + 1 }, scrollIntoView: true })
      view.focus()
    }
    void drawDiagram(box, this.source).then(() => {
      if (box.isConnected) view.requestMeasure()
    })
    return box
  }
}

export class MathPreview extends WidgetType {
  constructor(readonly text: string, readonly block: boolean) { super() }
  eq(other: MathPreview) { return other.text === this.text && other.block === this.block }
  toDOM(view: EditorView) {
    const box = document.createElement(this.block ? 'div' : 'span')
    box.className = 'md-formula'
    const html = this.block ? markdown.render(this.text) : markdown.renderInline(this.text)
    box.append(DOMPurify.sanitize(html, { RETURN_DOM_FRAGMENT: true }) ?? this.text)
    box.onmousedown = event => {
      if (event.button !== 0) return
      event.preventDefault()
      const anchor = view.posAtDOM(box) + (this.block ? (this.text.startsWith('$$\n') ? 3 : 2) : 1)
      view.dispatch({ selection: { anchor } })
      view.focus()
    }
    return box
  }
}

class TablePreview extends WidgetType {
  constructor(readonly text: string) { super() }
  eq(other: TablePreview) { return other.text === this.text }
  toDOM(view: EditorView) {
    const box = document.createElement('div')
    box.className = 'md-table-preview'
    box.append(DOMPurify.sanitize(markdown.render(this.text), { RETURN_DOM_FRAGMENT: true }) ?? this.text)
    // Chrome 的输入法会将表格结构间的换行计入相邻编辑行的组词偏移。
    // 仅清理结构节点的空白，不改动单元格内部的文本。
    for (const parent of [box, ...box.querySelectorAll('table,thead,tbody,tr')]) {
      for (const child of [...parent.childNodes]) {
        if (child.nodeType === Node.TEXT_NODE && !child.textContent?.trim()) child.remove()
      }
    }
    box.querySelectorAll('img').forEach(applyImageWidth)
    box.onmousedown = event => {
      if (event.button !== 0) return
      // 预览留白也属于不可编辑的控件，阻止浏览器把原生选区移入其中。
      event.preventDefault()
      const cell = (event.target as Element).closest<HTMLTableCellElement>('td,th')
      if (!cell) {
        view.focus()
        return
      }
      const start = view.posAtDOM(box)
      const rowIndex = (cell.parentElement as HTMLTableRowElement).rowIndex
      const line = view.state.doc.line(view.state.doc.lineAt(start).number + rowIndex + Number(rowIndex > 0))
      let node = syntaxTree(view.state).resolveInner(line.from + line.text.length - line.text.trimStart().length, 1)
      while (node.parent && node.parent.name !== 'Table') node = node.parent
      if (!node.parent) return
      const selection = tableCells(node, view.state.doc)[cell.cellIndex] ?? { anchor: line.to }
      view.dispatch({ selection, scrollIntoView: true })
      view.focus()
    }
    box.onclick = event => event.preventDefault()
    return box
  }
}

class ContainerPreview extends WidgetType {
  constructor(readonly text: string) { super() }
  eq(other: ContainerPreview) { return other.text === this.text }
  toDOM(view: EditorView) {
    const box = document.createElement('div')
    box.className = 'md-container prose'
    box.append(DOMPurify.sanitize(markdown.render(this.text), { RETURN_DOM_FRAGMENT: true }) ?? this.text)
    box.querySelectorAll('img').forEach(applyImageWidth)
    box.addEventListener('toggle', () => view.requestMeasure(), true)
    box.onmousedown = event => {
      if (event.button !== 0 || (event.target as Element).closest('summary')) return
      event.preventDefault()
      const line = view.state.doc.lineAt(view.posAtDOM(box))
      const anchor = Math.min(line.to + 1, view.state.doc.length)
      view.dispatch({ effects: focus.of(true), selection: { anchor }, scrollIntoView: true })
      view.focus()
    }
    box.onclick = event => {
      if (!(event.target as Element).closest('summary')) event.preventDefault()
    }
    return box
  }
}

type Region = { from: number, to: number }
const cached = new WeakMap<EditorState['doc'], Region[]>()
function containers(state: EditorState) {
  const doc = state.doc
  const previous = cached.get(doc)
  if (previous) return previous
  const result: Region[] = []
  cached.set(doc, result)
  const text = doc.toString()
  if (!/^ {0,3}(?::::|>\s*\[!)/m.test(text)) return result
  const tokens: ReturnType<typeof markdown.parse> = []
  markdown.block.parse(text, markdown, {}, tokens)
  for (const token of tokens) {
    if (token.level || !token.map) continue
    const [start, end] = token.map
    const line = doc.line(start + 1)
    if (/^container_(details|tip|warning|danger|info)_open$/.test(token.type)) {
      if (end < doc.lines && /^:{3,}\s*$/.test(doc.line(end + 1).text.trim()))
        result.push({ from: line.from, to: doc.line(end + 1).to })
    } else if (token.type === 'blockquote_open' && /^>\s*\[!(note|tip|important|warning|caution)\]/i.test(line.text.trim())) {
      result.push({ from: line.from, to: doc.line(end).to })
    }
  }
  return result
}

function previews(state: EditorState, focused: boolean) {
  const ranges: Range<Decoration>[] = []
  const active = (from: number, to: number) => focused && state.selection.ranges.some(r => r.from <= to && r.to >= from)
  const blocks = containers(state)
  const notes = footnotes(state)
  if (notes.html) {
    ranges.push(Decoration.widget({ block: true, side: 1, widget: new FootnoteList(notes.html) }).range(state.doc.length))
    for (const { from, to } of notes.definitions) {
      if (!active(from, to) && !blocks.some(b => b.from < to && b.to > from))
        ranges.push(Decoration.replace({ block: true }).range(from, to))
    }
  }
  for (const { from, to } of blocks) {
    if (!active(from, to)) ranges.push(Decoration.replace({
      widget: new ContainerPreview(state.sliceDoc(from, to)), block: true,
    }).range(from, to))
  }
  let index = 0
  syntaxTree(state).iterate({
    enter({ name, from, to, node }) {
      if (name === 'Document') return
      while (index < blocks.length && blocks[index].to <= from) index++
      if (index < blocks.length && blocks[index].from < to && !active(blocks[index].from, blocks[index].to)) return false
      if ((name === 'Table' || name === 'DisplayMath' || (name === 'FencedCode' && isDiagram(state, node))) &&
          !active(from, to)) {
        const text = state.sliceDoc(from, to)
        const widget = name === 'Table' ? new TablePreview(text)
          : name === 'DisplayMath' ? new MathPreview(text, true)
          : new DiagramPreview(text.split('\n').slice(1, -1).join('\n'))
        ranges.push(Decoration.replace({ widget, block: true }).range(from, to))
      }
      return false
    },
  })
  return { focused, decorations: Decoration.set(ranges, true) }
}

// 跨行替换需要在 CodeMirror 计算视口之前提供。
export const blockPreview = [
  EditorView.focusChangeEffect.of((_, focused) => focus.of(focused)),
  StateField.define({
    create: state => previews(state, false),
    update(value, tr) {
      let focused = value.focused
      for (const effect of tr.effects) if (effect.is(focus)) focused = effect.value
      if (!tr.docChanged && !tr.selection && focused === value.focused &&
          syntaxTree(tr.state) === syntaxTree(tr.startState)) return value
      return previews(tr.state, focused)
    },
    provide: field => EditorView.decorations.from(field, value => value.decorations),
  }),
]
