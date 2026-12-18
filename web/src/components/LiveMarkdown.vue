<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { Compartment, EditorState, type Range } from '@codemirror/state'
import { Decoration, EditorView, WidgetType, keymap, placeholder, ViewPlugin, type ViewUpdate } from '@codemirror/view'
import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { syntaxTree } from '@codemirror/language'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'

const props = defineProps<{ modelValue: string, readonly: boolean, position?: number }>()
const emit = defineEmits<{ 'update:modelValue': [text: string], position: [value: number] }>()
const host = ref<HTMLElement>()
const lock = new Compartment()
let editor: EditorView | undefined
const line = ref(0)
function jump(index: number) {
  if (!editor) return
  const anchor = editor.state.doc.line(Math.min(index + 1, editor.state.doc.lines)).from
  editor.dispatch({ selection: { anchor }, effects: EditorView.scrollIntoView(anchor, { y: 'start', yMargin: 6 }) })
  editor.focus()
}
defineExpose({ focus: () => editor?.focus(), line, jump })

class Marker extends WidgetType {
  constructor(readonly text: string) { super() }
  eq(other: Marker) { return other.text === this.text }
  toDOM() {
    const span = document.createElement('span')
    span.textContent = this.text
    span.className = 'md-marker'
    return span
  }
  ignoreEvent() { return false }
}

const styles: Record<string, string> = {
  StrongEmphasis: 'bold', Emphasis: 'italic', Strikethrough: 'strike', InlineCode: 'code', Link: 'link',
}
function decorate(view: EditorView) {
  const { state, viewport } = view
  const ranges: Range<Decoration>[] = []
  const selected = (from: number, to: number) => view.hasFocus &&
    state.selection.ranges.some(r => r.from <= to && r.to >= from)
  function mark(from: number, to: number, style: string) {
    if (to > from) ranges.push(Decoration.mark({ class: 'md-' + style }).range(from, to))
  }
  function conceal(from: number, to: number, active: boolean) {
    if (active) mark(from, to, 'syntax')
    else if (to > from && state.doc.lineAt(from).number === state.doc.lineAt(to).number)
      ranges.push(Decoration.replace({}).range(from, to))
  }
  syntaxTree(state).iterate({
    from: viewport.from, to: viewport.to,
    enter({ name, from, to, node }) {
      const line = state.doc.lineAt(from)
      const here = selected(line.from, line.to)
      if (name.startsWith('ATXHeading')) {
        ranges.push(Decoration.line({ class: 'md-heading md-h' + name.slice(-1) }).range(line.from))
      } else if (name === 'HeaderMark') {
        conceal(from, to + (state.sliceDoc(to, to + 1) === ' ' ? 1 : 0), here)
      } else if (name === 'ListMark' || name === 'QuoteMark' || name === 'TaskMarker') {
        const symbol = name === 'TaskMarker' ? (state.sliceDoc(from, to) === '[ ]' ? '☐' : '☑')
          : name === 'QuoteMark' ? '┃'
          : node.parent?.parent?.name === 'BulletList' ? '•' : ''
        if (here || !symbol) mark(from, to, 'syntax')
        else ranges.push(Decoration.replace({ widget: new Marker(symbol) }).range(from, to))
      } else if (name === 'Link' && node.getChildren('LinkMark').length === 2 && !node.getChild('LinkLabel')) {
        const wiki = from > 0 && state.sliceDoc(from - 1, from) === '[' && state.sliceDoc(to, to + 1) === ']'
        const start = wiki ? from - 1 : from
        const end = wiki ? to + 1 : to
        const active = selected(start, end)
        const text = state.sliceDoc(from + 1, to - 1)
        const alias = wiki && !active && !text.endsWith('|') ? text.lastIndexOf('|') + 1 : 0
        conceal(start, from + 1 + alias, active)
        conceal(to - 1, end, active)
        if (text) ranges.push(Decoration.mark({
          class: wiki ? 'md-link' : 'md-reference',
          attributes: wiki ? { 'data-note-target': text, title: text.split('|')[0] } : {},
        }).range(from + 1 + alias, to - 1))
      } else if (styles[name]) {
        mark(from, to, styles[name])
        const active = selected(from, to)
        if (name === 'Link') {
          const marks = node.getChildren('LinkMark')
          if (marks.length >= 2) {
            conceal(from, marks[0].to, active)
            conceal(marks[1].from, to, active)
          }
        } else {
          for (let part = node.firstChild; part; part = part.nextSibling) {
            if (part.name.endsWith('Mark')) conceal(part.from, part.to, active)
          }
        }
      } else if (name === 'FencedCode') {
        const active = selected(from, to)
        for (const marker of node.getChildren('CodeMark')) conceal(marker.from, marker.to, active)
        const info = node.getChild('CodeInfo')
        if (info) conceal(info.from, info.to, active)
      } else if (name === 'CodeText') mark(from, to, 'code')
    },
  })
  return Decoration.set(ranges, true)
}
const live = ViewPlugin.fromClass(class {
  decorations: ReturnType<typeof decorate>
  constructor(view: EditorView) { this.decorations = decorate(view) }
  update(update: ViewUpdate) {
    if (update.docChanged || update.selectionSet || update.focusChanged || update.viewportChanged ||
        syntaxTree(update.startState) !== syntaxTree(update.state)) this.decorations = decorate(update.view)
  }
}, { decorations: plugin => plugin.decorations })

onMounted(() => {
  editor = new EditorView({
    parent: host.value,
    doc: props.modelValue,
    extensions: [
      markdown({ extensions: GFM }), history(), keymap.of([...historyKeymap, ...defaultKeymap]),
      live, EditorView.lineWrapping, placeholder('开始写作…'),
      lock.of(EditorState.readOnly.of(props.readonly)),
      EditorView.contentAttributes.of({ 'aria-label': 'Markdown 正文', spellcheck: 'false' }),
      EditorView.updateListener.of(update => {
        if (update.selectionSet || update.docChanged)
          line.value = update.state.doc.lineAt(update.state.selection.main.head).number - 1
        if (update.docChanged) emit('update:modelValue', update.state.doc.toString())
      }),
      EditorView.domEventHandlers({
        mousedown: event => {
          if (event.button !== 0 || !(event.target as Element).closest('[data-note-target]')) return false
          event.preventDefault()
          return true
        },
        scroll: (_, view) => {
        const top = view.scrollDOM.scrollTop
        emit('position', top)
        const block = view.lineBlockAtHeight(top + 10)
        line.value = view.state.doc.lineAt(block.from).number - 1
      } }),
    ],
  })
  const position = props.position
  if (position) {
    // 等 CodeMirror 按实际字体测量行高后再恢复滚动位置。
    editor.requestMeasure({
      read: () => position,
      write: (top, view) => { view.scrollDOM.scrollTop = top },
    })
  }
})
watch(() => props.readonly, value => editor?.dispatch({ effects: lock.reconfigure(EditorState.readOnly.of(value)) }))
onBeforeUnmount(() => editor?.destroy())
</script>

<template><div ref="host" class="live" /></template>

<style scoped>
.live { flex: 1; min-height: 0; min-width: 0; }
.live :deep(.cm-editor) { height: 100%; outline: none; }
.live :deep(.cm-scroller) { overflow: auto; font: 17px/1.95 var(--sans); }
.live :deep(.cm-content) { padding: 0 0 12vh; caret-color: var(--accent); }
.live :deep(.cm-line) { padding: 0; }
.live :deep(.md-heading) { font-weight: 700; font-size: 1.1em; line-height: 1.55; padding: .4em 0; }
.live :deep(.md-h1) { font-size: 1.75em; }
.live :deep(.md-h2) { font-size: 1.4em; }
.live :deep(.md-h3) { font-size: 1.18em; }
.live :deep(.md-bold) { font-weight: 700; }
.live :deep(.md-italic) { font-style: italic; }
.live :deep(.md-strike) { text-decoration: line-through; }
.live :deep(.md-link) { color: var(--accent); text-decoration: underline; }
.live :deep(.md-reference) { color: var(--accent); }
.live :deep([data-note-target]) { cursor: pointer; }
.live :deep(.md-code) { font: .92em var(--mono); background: var(--surface); }
.live :deep(.md-syntax) { color: var(--muted); font-weight: 400; }
.live :deep(.md-marker) { color: var(--accent); }
</style>
