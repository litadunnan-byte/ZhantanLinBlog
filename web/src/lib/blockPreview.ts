import { StateEffect, StateField, type EditorState, type Range } from '@codemirror/state'
import { Decoration, EditorView, WidgetType } from '@codemirror/view'
import { syntaxTree } from '@codemirror/language'
import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'
import { tableCells } from './markdownKeys'
import { applyImageWidth } from './imageWidth'
import { withMath } from './mathRenderer'
import { drawDiagram } from './diagrams'
import type { SyntaxNode } from '@lezer/common'

const markdown = withMath(new MarkdownIt({ html: false }))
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

function previews(state: EditorState, focused: boolean) {
  const ranges: Range<Decoration>[] = []
  syntaxTree(state).iterate({
    enter({ name, from, to, node }) {
      if (name === 'Document') return
      if ((name === 'Table' || name === 'DisplayMath' || (name === 'FencedCode' && isDiagram(state, node))) &&
          !(focused && state.selection.ranges.some(r => r.from <= to && r.to >= from))) {
        const text = state.sliceDoc(from, to)
        const widget = name === 'Table' ? new TablePreview(text)
          : name === 'DisplayMath' ? new MathPreview(text, true)
          : new DiagramPreview(text.split('\n').slice(1, -1).join('\n'))
        ranges.push(Decoration.replace({ widget, block: true }).range(from, to))
      }
      return false
    },
  })
  return { focused, decorations: Decoration.set(ranges) }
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
