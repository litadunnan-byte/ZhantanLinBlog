import type { EditorState } from '@codemirror/state'
import { EditorView, WidgetType } from '@codemirror/view'
import { syntaxTree } from '@codemirror/language'
import DOMPurify from 'dompurify'
import { createMarkdown } from './createMarkdown'

const markdown = createMarkdown()
type Note = { id: number, label?: string, subId?: number }
type Index = {
  markers: Map<number, string>
  targets: Map<string, number>
  definitions: { from: number, to: number }[]
  html: string
}
const cache = new WeakMap<EditorState['doc'], Index>()

export function footnotes(state: EditorState): Index {
  const doc = state.doc
  const cached = cache.get(doc)
  if (cached) return cached
  const result: Index = { markers: new Map(), targets: new Map(), definitions: [], html: '' }
  cache.set(doc, result)
  const source = doc.toString()
  if (!source.includes('^[') && !source.includes('[^')) return result
  const env = {}
  const tokens = markdown.parse(source, env)
  const tail = tokens.findIndex(t => t.type === 'footnote_block_open')
  if (tail < 0) return result
  const notes = tokens.slice(tail)
  result.html = markdown.renderer.render(notes, markdown.options, env)
  const references: Note[] = []
  for (const token of tokens.slice(0, tail)) {
    for (const child of token.children ?? []) {
      if (child.type === 'footnote_ref') references.push(child.meta as Note)
    }
  }
  let index = 0
  syntaxTree(state).iterate({
    enter({ name, from, to }) {
      if (name !== 'NoteMarker') return
      const ref = references[index]
      const raw = state.sliceDoc(from, to)
      if (!ref || (ref.label ? raw !== '[^' + ref.label + ']' : !raw.startsWith('^['))) return
      index++
      const number = String(ref.id + 1)
      const key = number + (ref.subId ? ':' + ref.subId : '')
      result.markers.set(from, key)
      result.targets.set('fnref' + key, from)
    },
  })
  // 命名脚注的正文由 markdown-it 移到末尾，保留源码范围供点击编辑。
  let note: Note | undefined
  for (const token of notes) {
    if (token.type === 'footnote_open') note = token.meta as Note
    if (token.type === 'footnote_close') note = undefined
    if (!note?.label || !token.map) continue
    const first = doc.line(token.map[0] + 1)
    if (!first.text.trimStart().startsWith('[^' + note.label + ']:')) continue
    const key = 'fn' + (note.id + 1)
    if (result.targets.has(key)) continue
    result.targets.set(key, first.from)
    result.definitions.push({ from: first.from, to: doc.line(token.map[1]).to })
  }
  return result
}

export class FootnoteMarker extends WidgetType {
  constructor(readonly key: string) { super() }
  eq(other: FootnoteMarker) { return other.key === this.key }
  toDOM(view: EditorView) {
    const marker = document.createElement('sup')
    marker.className = 'md-note-marker'
    const link = document.createElement('a')
    const id = 'fn' + this.key.split(':')[0]
    link.href = '#' + id
    link.textContent = '[' + this.key + ']'
    link.onmousedown = event => event.preventDefault()
    link.onclick = event => {
      event.preventDefault()
      view.dispatch({ effects: EditorView.scrollIntoView(view.state.doc.length, { y: 'end' }) })
      requestAnimationFrame(() => {
        view.contentDOM.querySelector<HTMLElement>('[data-note-id="' + id + '"]')?.scrollIntoView({ block: 'center' })
      })
    }
    marker.append(link)
    return marker
  }
}

export class FootnoteList extends WidgetType {
  constructor(readonly html: string) { super() }
  eq(other: FootnoteList) { return this.html === other.html }
  toDOM(view: EditorView) {
    const box = document.createElement('div')
    box.className = 'prose md-footnotes'
    box.append(DOMPurify.sanitize(this.html, { RETURN_DOM_FRAGMENT: true }) ?? '')
    for (const item of box.querySelectorAll<HTMLElement>('.footnote-item')) {
      item.dataset.noteId = item.id
      item.removeAttribute('id')
    }
    box.onmousedown = event => event.preventDefault()
    box.onclick = event => {
      const target = event.target as Element
      const link = target.closest<HTMLAnchorElement>('a')
      if (link && !link.classList.contains('footnote-backref')) return
      event.preventDefault()
      const key = link?.hash.slice(1) ?? target.closest<HTMLElement>('.footnote-item')?.dataset.noteId
      if (!key) return
      const positions = footnotes(view.state).targets
      const anchor = positions.get(key) ?? positions.get(key.replace(/^fn/, 'fnref'))
      if (anchor === undefined) return
      view.focus()
      view.dispatch({ selection: { anchor }, effects: EditorView.scrollIntoView(anchor, { y: 'center' }) })
    }
    return box
  }
}
