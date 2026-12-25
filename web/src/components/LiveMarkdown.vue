<script setup lang="ts">
import { inject, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { Compartment, EditorState, StateEffect, type Range } from '@codemirror/state'
import { Decoration, EditorView, WidgetType, keymap, placeholder, ViewPlugin, type ViewUpdate } from '@codemirror/view'
import { defaultKeymap, history, historyKeymap, undo, redo, undoDepth, redoDepth } from '@codemirror/commands'
import { Bold, Italic, Strikethrough, Code, Link2, List, ListOrdered, ListChecks, TextQuote, Undo2, Redo2 } from 'lucide-vue-next'
import { ImagePlus, ImageUp, Images, SquareCode, Table2 } from 'lucide-vue-next'
import { downloadImage, imageBody, imageOptions } from '../lib/imageUpload'
import { formatBlock, insertImage, insertLink, toggleCodeBlock, wrapSelection } from '../lib/markdownBlocks'
import { Highlighter, Superscript, Subscript, NotepadText, Lightbulb, Info, TriangleAlert, OctagonAlert, ChevronsDownUp, ChevronDown } from 'lucide-vue-next'
import { tableBoundary } from '../lib/tableBoundary'
import { codeFolding, foldEffect, foldedRanges, syntaxTree, unfoldEffect } from '@codemirror/language'
import { markdown } from '@codemirror/lang-markdown'
import { GFM } from '@lezer/markdown'
import { markdownKeys } from '../lib/markdownKeys'
import { codeHeader } from '../lib/codeHeader'
import { deletePair, pairHandler } from '../lib/markdownPairs'
import { documentSearch, markdownShortcuts, toggleEmphasis } from '../lib/markdownShortcuts'
import { insertTable, slashCommands } from '../lib/slashCommands'
import { blockPreview, isDiagram, MathPreview } from '../lib/blockPreview'
import { mathSyntax } from '../lib/mathSyntax'
import { inlineSyntax } from '../lib/inlineSyntax'
import { footnotes, FootnoteMarker } from '../lib/footnotePreview'
import { imageSize } from '../lib/imageWidth'

const props = defineProps<{ modelValue: string, readonly: boolean, position?: number, owner: number, mediaId?: string, cover: string }>()
const emit = defineEmits<{ 'update:modelValue': [text: string], 'update:cover': [url: string], position: [value: number] }>()
const host = ref<HTMLElement>()
const lock = new Compartment()
let editor: EditorView | undefined
const picker = ref<HTMLInputElement>()
const openGallery = inject<() => void>('openImageLibrary')!
function insertGalleryImage(url: string) {
  if (!editor || editor.state.readOnly) return
  const { from, to } = editor.state.selection.main
  const alt = editor.state.sliceDoc(from, to).replace(/[\[\]\\\r\n]/g, '') || '图片'
  const insert = '![' + alt + '](' + url + ')\n'
  editor.dispatch({ changes: { from, to, insert }, selection: { anchor: from + insert.length },
    userEvent: 'input.image', scrollIntoView: true })
  editor.focus()
}
function browseImages() {
  openGallery()
  return true
}
const uploadStatus = ref('')
const uploads = new Set<{ pos: number, controller: AbortController }>()
function chooseImage() {
  picker.value?.click()
  return true
}
const uploading = ref(false)
async function uploadFile(file: File, path: string, preferences: ReturnType<typeof imageOptions>, signal: AbortSignal): Promise<string> {
  if (!props.mediaId) throw new Error('无法获取图片目录，请刷新后重试。')
  if (file.size > 10 * 1024 * 1024) throw new Error('单张图片不能超过 10 MB。')
  if (!/^image\/(png|jpeg|gif|webp)$/.test(file.type)) throw new Error('请选择 PNG、JPEG、GIF 或 WebP 图片。')
  const body = await imageBody(file, preferences)
  const headers = new Headers({ 'X-Blog-Request': '1' })
  if (body instanceof Blob) headers.set('Content-Type', 'application/octet-stream')
  const response = await fetch(path, {
    method: 'POST', body, headers, signal: AbortSignal.any([signal, AbortSignal.timeout(60000)]),
  })
  if (response.status === 413) throw new Error('图片超过 10 MB 或 4000 万像素。')
  if (response.status === 415) throw new Error('图片格式不支持或文件损坏。')
  if (!response.ok) throw new Error('图片上传失败，请检查登录状态后重试。')
  const { url } = await response.json()
  if (!url?.startsWith(path + '/')) throw new Error('未取得图片地址。')
  return url
}
async function addImages(files: FileList, pos?: number) {
  const view = editor
  if (!view || props.readonly || !files.length) return
  const batch = Array.from(files)
  const preferences = imageOptions(props.owner)
  if (picker.value?.files === files) picker.value.value = ''
  const path = '/api/library/images/' + props.owner + '/' + props.mediaId
  const job = { pos: pos ?? view.state.selection.main.head, controller: new AbortController() }
  uploads.add(job)
  uploading.value = true
  uploadStatus.value = ''
  try {
    for (const file of batch) {
      const url = await uploadFile(file, path, preferences, job.controller.signal)
      if (job.controller.signal.aborted || view.state.readOnly) return
      const label = file.name.replace(/\.[^.]+$/, '').replace(/[\[\]\\\r\n]/g, '') || '图片'
      const insert = '![' + label + '](' + url + ')\n'
      const at = job.pos
      const move = view.state.selection.main.empty && view.state.selection.main.head === at
      view.dispatch({ changes: { from: at, insert }, userEvent: 'input.image',
        selection: move ? { anchor: at + insert.length } : undefined, scrollIntoView: move })
      job.pos = at + insert.length
    }
  } catch (error) {
    uploadStatus.value = error instanceof Error && error.message.endsWith('。') ? error.message : '图片上传中断，请重试。'
  } finally {
    uploads.delete(job)
    uploading.value = uploads.size > 0
  }
}
const line = ref(0)
const undoable = ref(false)
const redoable = ref(false)
const inlineTools = [
  { label: '粗体', shortcut: 'Ctrl+B', icon: Bold, run: toggleEmphasis('**') },
  { label: '斜体', shortcut: 'Ctrl+I', icon: Italic, run: toggleEmphasis('*') },
  { label: '删除线', icon: Strikethrough, run: toggleEmphasis('~~') },
  { label: '行内代码', icon: Code, run: toggleEmphasis('`') },
  { label: '代码块', icon: SquareCode, run: toggleCodeBlock },
  { label: '插入链接', icon: Link2, run: insertLink },
  { label: '插入外链图片', icon: ImagePlus, run: insertImage },
]
const selectionTools = [
  ...inlineTools,
  { label: '高亮', icon: Highlighter, run: toggleEmphasis('==') },
]
const toolGroups = [
  { label: '上下标', icon: Superscript, options: [
  { label: '上标', icon: Superscript, run: toggleEmphasis('^') },
  { label: '下标', icon: Subscript, run: toggleEmphasis('~') },
  ] },
  { label: '提示块类型', icon: Lightbulb, options: [
  { label: '提示块', icon: Lightbulb, run: wrapSelection('tip') },
  { label: '信息块', icon: Info, run: wrapSelection('info') },
  { label: '警告块', icon: TriangleAlert, run: wrapSelection('warning') },
  { label: '危险块', icon: OctagonAlert, run: wrapSelection('danger') },
  ] },
]
const groupOpen = ref('')
const groupAbove = ref(false)
function openGroup(event: MouseEvent, label: string) {
  const bounds = (event.currentTarget as HTMLElement).getBoundingClientRect()
  groupAbove.value = bounds.bottom + 170 > window.innerHeight
  groupOpen.value = label
}
const trailingTools = [
  { label: '折叠内容', icon: ChevronsDownUp, run: wrapSelection('details') },
  { label: '脚注', icon: NotepadText, run: wrapSelection('footnote') },
]
const tools = [
  ...inlineTools,
  { label: '上传本地图片', icon: ImageUp, run: chooseImage },
  { label: '从图库插入', icon: Images, run: browseImages },
  { label: '插入表格', icon: Table2, run: insertTable },
  { label: '无序列表', icon: List, run: formatBlock('bullet') },
  { label: '有序列表', icon: ListOrdered, run: formatBlock('ordered') },
  { label: '任务列表', icon: ListChecks, run: formatBlock('task') },
  { label: '引用', icon: TextQuote, run: formatBlock('quote') },
]
const floating = ref<HTMLElement>()
const placement = ref<{ left: string, top: string }>()
watch(placement, value => { if (!value) groupOpen.value = '' })
let frame = 0
let dragging = false
let dismissed = false

function positionTools() {
  frame = 0
  const bar = floating.value
  const selection = window.getSelection()
  if (!editor?.hasFocus || !bar || !host.value || dragging || dismissed || props.readonly ||
      editor.compositionStarted || editor.state.selection.ranges.length !== 1 ||
      !selection?.rangeCount || selection.isCollapsed || !editor.contentDOM.contains(selection.anchorNode)) {
    placement.value = undefined
    return
  }
  const range = selection.getRangeAt(0)
  const text = range.getBoundingClientRect()
  const bounds = editor.scrollDOM.getBoundingClientRect()
  const origin = host.value.getBoundingClientRect()
  const { width, height } = bar.getBoundingClientRect()
  const above = text.top - height - 6
  const top = above >= bounds.top ? above : text.bottom + 6
  if (!text.width || text.bottom <= bounds.top || text.top >= bounds.bottom ||
      top + height > bounds.bottom || width > bounds.width) {
    placement.value = undefined
    return
  }
  const left = Math.max(bounds.left, Math.min(bounds.right - width, (text.left + text.right - width) / 2))
  placement.value = { left: left - origin.left + 'px', top: top - origin.top + 'px' }
}
function scheduleTools() {
  if (!frame && (placement.value || (editor?.hasFocus && !editor.state.selection.main.empty)))
    frame = requestAnimationFrame(positionTools)
}
function finishSelection() {
  if (!dragging) return
  dragging = false
  scheduleTools()
}
function dismissTools() {
  if (groupOpen.value) {
    groupOpen.value = ''
    return true
  }
  if (!placement.value) return false
  dismissed = true
  placement.value = undefined
  return true
}
function applyFormat(command: (view: EditorView) => boolean) {
  if (!editor || props.readonly) return
  groupOpen.value = ''
  command(editor)
  if (command === browseImages) return
  editor.focus()
  if (command === insertLink || command === insertImage || command === insertTable) {
    dismissed = true
    placement.value = undefined
  }
}
function jump(index: number) {
  if (!editor) return
  const anchor = editor.state.doc.line(Math.min(index + 1, editor.state.doc.lines)).from
  editor.dispatch({ selection: { anchor }, effects: EditorView.scrollIntoView(anchor, { y: 'start', yMargin: 6 }) })
  editor.focus()
}
function toggleTask(index: number) {
  if (!editor || editor.state.readOnly || index >= editor.state.doc.lines) return
  const row = editor.state.doc.line(index + 1)
  const offset = row.text.search(/\[[ xX]\]/)
  const start = row.from + offset
  if (offset < 0 || syntaxTree(editor.state).resolveInner(start, 1).name !== 'TaskMarker') return
  editor.dispatch({
    changes: { from: start + 1, to: start + 2, insert: row.text[offset + 1] === ' ' ? 'x' : ' ' },
    userEvent: 'input.task',
  })
}
defineExpose({ focus: () => editor?.focus(), line, jump, toggleTask, insertGalleryImage })

class CodeHeader extends WidgetType {
  constructor(readonly language: string, readonly start: number, readonly end: number) { super() }
  eq(other: CodeHeader) {
    return other.language === this.language && other.start === this.start && other.end === this.end
  }
  toDOM(view: EditorView) {
    return codeHeader(this.language, () => view.state.sliceDoc(this.start, this.end))
  }
}

class TaskBox extends WidgetType {
  constructor(readonly index: number, readonly checked: boolean) { super() }
  eq(other: TaskBox) { return other.index === this.index && other.checked === this.checked }
  toDOM(view: EditorView) {
    const input = document.createElement('input')
    input.type = 'checkbox'
    input.className = 'md-task'
    input.checked = this.checked
    input.setAttribute('aria-label', '切换任务完成状态')
    input.onmousedown = event => event.preventDefault()
    input.onchange = () => {
      toggleTask(this.index)
      view.focus()
    }
    return input
  }
}

class ListFold extends WidgetType {
  constructor(readonly from: number, readonly to: number, readonly folded: boolean) { super() }
  eq(other: ListFold) { return other.from === this.from && other.to === this.to && other.folded === this.folded }
  toDOM(view: EditorView) {
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'md-fold'
    button.setAttribute('aria-label', this.folded ? '展开子列表' : '收起子列表')
    button.setAttribute('aria-expanded', String(!this.folded))
    button.onmousedown = event => event.preventDefault()
    button.onclick = () => {
      const { from, to } = this
      const head = view.state.selection.main.head
      view.dispatch({
        effects: (this.folded ? unfoldEffect : foldEffect).of({ from, to }),
        selection: !this.folded && head > from && head <= to ? { anchor: from } : undefined,
      })
    }
    return button
  }
}

const descriptionDialog = ref<HTMLDialogElement>()
const alternative = ref('')
const caption = ref('')
const asCover = ref(false)
const remote = ref('')
const transfer = ref(false)
const transferring = ref(false)
const transferError = ref('')
const replacement = ref<HTMLInputElement>()
let controller: AbortController | undefined
let applyDescription: ((url?: string) => void) | undefined
function cancelDescription() {
  controller?.abort()
  controller = undefined
  transferring.value = false
  applyDescription = undefined
}
async function saveDescription() {
  if (transferring.value) return
  const task = controller = new AbortController()
  let url: string | undefined
  try {
    if (remote.value && transfer.value) {
      transferring.value = true
      const file = replacement.value?.files?.[0] ?? await downloadImage(remote.value, task.signal)
      url = await uploadFile(file, '/api/library/images/' + props.owner + '/' + props.mediaId,
        imageOptions(props.owner), task.signal)
    }
    if (task.signal.aborted || !descriptionDialog.value?.open) return
    applyDescription?.(url)
    descriptionDialog.value.close()
    editor?.focus()
  } catch (error) {
    if (!task.signal.aborted) transferError.value = error instanceof Error && error.message.endsWith('。')
      ? error.message : '无法读取或转存图片，请检查网络或图片站的跨域限制。'
  } finally {
    if (controller === task) transferring.value = false
  }
}
class ImagePreview extends WidgetType {
  constructor(readonly src: string, readonly alt: string, readonly title: string, readonly raw: string) { super() }
  eq(other: ImagePreview) { return this.raw === other.raw }
  toDOM(view: EditorView) {
    const frame = document.createElement('span')
    frame.className = 'image-frame'
    const { alt, width } = imageSize(this.alt)
    const img = document.createElement('img')
    img.className = 'md-image'
    img.alt = alt.replace(/\\([\[\]\\])/g, '$1')
    img.title = this.title.slice(1, -1).replace(/\\(["'()\\])/g, '$1')
    if (width) img.width = width
    img.draggable = false
    img.loading = 'lazy'
    img.referrerPolicy = 'no-referrer'
    img.onload = img.onerror = () => { if (img.isConnected) view.requestMeasure() }
    img.onmousedown = event => {
      if (event.button !== 0) return
      event.preventDefault()
      const anchor = view.posAtDOM(frame)
      view.focus()
      view.dispatch({ selection: { anchor } })
    }
    img.src = this.src
    const handle = document.createElement('span')
    handle.className = 'image-resize'
    handle.title = '拖动调整宽度'
    handle.onpointerdown = event => {
      if (event.button !== 0 || view.state.readOnly || !img.naturalWidth) return
      event.preventDefault()
      event.stopPropagation()
      const original = img.getAttribute('width')
      const start = img.getBoundingClientRect().width
      const doc = view.state.doc
      const from = view.posAtDOM(frame) + 2 + alt.length
      handle.setPointerCapture(event.pointerId)
      frame.classList.add('resizing')
      handle.onpointermove = move => {
        img.width = Math.max(32, Math.round(start + move.clientX - event.clientX))
        frame.dataset.size = img.offsetWidth + ' px'
        view.requestMeasure()
      }
      handle.onlostpointercapture = () => {
        handle.onpointermove = handle.onpointerup = null
        frame.classList.remove('resizing')
        if (original === null) img.removeAttribute('width')
        else img.setAttribute('width', original)
        view.requestMeasure()
      }
      handle.onpointerup = () => {
        if (doc !== view.state.doc || view.state.readOnly || img.offsetWidth === Math.round(start)) return
        view.dispatch({ changes: { from, to: from + this.alt.length - alt.length,
          insert: '|' + img.offsetWidth }, userEvent: 'input.resize' })
      }
    }
    const edit = document.createElement('button')
    edit.type = 'button'
    edit.className = 'image-description'
    edit.textContent = '编辑说明'
    edit.onmousedown = event => event.preventDefault()
    edit.onclick = () => {
      if (view.state.readOnly) return
      const from = view.posAtDOM(frame)
      const doc = view.state.doc
      alternative.value = img.alt
      caption.value = img.title
      asCover.value = props.cover === this.src
      remote.value = /^https?:\/\//i.test(this.src) ? this.src : ''
      transfer.value = false
      transferError.value = ''
      applyDescription = (url = this.src) => {
        if (view.state.readOnly || view.state.doc !== doc) throw new Error('正文已更改，请关闭后重新选择图片。')
        if (asCover.value) emit('update:cover', url)
        else if (props.cover === this.src) emit('update:cover', '')
        if (url === this.src && alternative.value === img.alt && caption.value === img.title) return
        const label = alternative.value === img.alt ? alt : alternative.value.replace(/[\[\]\\]/g, '\\$&')
        const suffix = this.alt.slice(alt.length)
        const title = caption.value === img.title ? this.title :
          caption.value ? '"' + caption.value.replace(/["\\]/g, '\\$&') + '"' : ''
        const insert = '![' + label + suffix + '](' + url + (title ? ' ' + title : '') + ')'
        if (insert !== this.raw) view.dispatch({ changes: { from, to: from + this.raw.length, insert },
          userEvent: 'input.image' })
      }
      descriptionDialog.value?.showModal()
    }
    frame.append(img, handle, edit)
    return frame
  }
}

class Marker extends WidgetType {
  constructor(readonly text: string, readonly source: string) { super() }
  eq(other: Marker) { return other.text === this.text && other.source === this.source }
  toDOM() {
    const span = document.createElement('span')
    const icon = document.createElement('span')
    icon.textContent = this.text
    span.append(icon)
    span.className = this.text === '•' ? 'md-marker md-bullet' : 'md-marker'
    span.dataset.source = this.source
    return span
  }
  ignoreEvent() { return false }
}

const styles: Record<string, string> = {
  Highlight: 'highlight', Superscript: 'sup', Subscript: 'sub',
  StrongEmphasis: 'bold', Emphasis: 'italic', Strikethrough: 'strike', InlineCode: 'code', Link: 'link',
}
function decorate(view: EditorView) {
  const { state, viewport } = view
  const ranges: Range<Decoration>[] = []
  const focused = view.hasFocus || view.dom.querySelector('.cm-search :focus') !== null
  const selected = (from: number, to: number, adjacent = false) => focused &&
    state.selection.ranges.some(r => r.empty
      ? (adjacent ? r.head > from : r.head >= from) && r.head <= to
      : r.from < to && r.to > from)
  function mark(from: number, to: number, style: string) {
    if (to > from) ranges.push(Decoration.mark({ class: 'md-' + style }).range(from, to))
  }
  function conceal(from: number, to: number, active: boolean) {
    if (active) return mark(from, to, 'syntax')
    // 视图插件不能替换换行符，跨行链接的目标按行隐藏。
    for (let pos = from; pos < to;) {
      const end = Math.min(state.doc.lineAt(pos).to, to)
      if (end > pos) ranges.push(Decoration.replace({}).range(pos, end))
      pos = end + 1
    }
  }
  syntaxTree(state).iterate({
    from: viewport.from, to: viewport.to,
    enter({ name, from, to, node }) {
      const line = state.doc.lineAt(from)
      const here = selected(line.from, line.to)
      if (name === 'NoteMarker') {
        const key = footnotes(state).markers.get(from)
        const editing = focused && state.selection.ranges.some(r => r.from < to && (r.empty ? r.head >= from : r.to > from))
        if (key && !editing)
          ranges.push(Decoration.replace({ widget: new FootnoteMarker(key) }).range(from, to))
        return false
      } else if (name === 'InlineMath') {
        if (!selected(from, to)) {
          const widget = new MathPreview(state.sliceDoc(from, to), false)
          ranges.push(Decoration.replace({ widget }).range(from, to))
        }
        return false
      } else if (name.startsWith('ATXHeading')) {
        ranges.push(Decoration.line({ class: 'md-heading md-h' + name.slice(-1) }).range(line.from))
      } else if (name === 'HeaderMark') {
        conceal(from, to + (state.sliceDoc(to, to + 1) === ' ' ? 1 : 0), here)
      } else if (name === 'ListItem' && to > line.to &&
          (node.getChild('BulletList') || node.getChild('OrderedList'))) {
        let folded = false
        foldedRanges(state).between(line.to, line.to, start => { if (start === line.to) folded = true })
        ranges.push(Decoration.widget({ widget: new ListFold(line.to, to, folded), side: -1 }).range(from))
      } else if (name === 'TaskMarker') {
        if (selected(from, to)) mark(from, to, 'syntax')
        else ranges.push(Decoration.replace({
          widget: new TaskBox(line.number - 1, state.sliceDoc(from, to) !== '[ ]'),
        }).range(from, to))
      } else if (name === 'ListMark' || name === 'QuoteMark') {
        const task = node.nextSibling?.name === 'Task' ? node.nextSibling.getChild('TaskMarker') : null
        if (task && node.parent?.parent?.name === 'BulletList') {
          conceal(from, task.from, selected(from, task.to))
          return
        }
        const symbol = name === 'QuoteMark' ? '┃'
          : node.parent?.parent?.name === 'BulletList' ? '•' : ''
        if (here || !symbol) mark(from, to, 'syntax')
        else ranges.push(Decoration.replace({ widget: new Marker(symbol, state.sliceDoc(from, to)) }).range(from, to))
      } else if (name === 'Image') {
        const url = node.getChild('URL')
        const end = node.getChildren('LinkMark')[1]
        if (url && end && to <= line.to && !selected(from, to)) {
          const src = state.sliceDoc(url.from, url.to)
          if ((/^https?:\/\//i.test(src) && URL.canParse(src)) ||
              /^\/api\/library\/images\/\d+\/[\da-f-]{36}\/[\da-f-]{36}(\.(png|jpeg|gif|webp)){1,2}$/.test(src)) {
            const alt = state.sliceDoc(from + 2, end.from)
            const title = node.getChild('LinkTitle')
            const widget = new ImagePreview(src, alt, title ? state.sliceDoc(title.from, title.to) : '', state.sliceDoc(from, to))
            ranges.push(Decoration.replace({ widget }).range(from, to))
          }
        }
        return false
      } else if (name === 'Link' && node.getChildren('LinkMark').length === 2 && !node.getChild('LinkLabel')) {
        const wiki = from > 0 && state.sliceDoc(from - 1, from) === '[' && state.sliceDoc(to, to + 1) === ']'
        const start = wiki ? from - 1 : from
        const end = wiki ? to + 1 : to
        const active = selected(start, end, node.prevSibling?.to === start && !!styles[node.prevSibling.name])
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
        // 相邻格式共用边界时，光标只展开前一段；非空选区按实际覆盖范围展开。
        const active = selected(from, to, node.prevSibling?.to === from && !!styles[node.prevSibling.name])
        if (name === 'Link') {
          const marks = node.getChildren('LinkMark')
          if (marks.length >= 2) {
            conceal(from, marks[0].to, active)
            conceal(marks[1].from, to, active)
          }
        } else {
          const delimiter = name === 'InlineCode' ? 'CodeMark'
            : name === 'StrongEmphasis' ? 'EmphasisMark' : name + 'Mark'
          for (const part of node.getChildren(delimiter)) conceal(part.from, part.to, active)
        }
      } else if (name === 'FencedCode') {
        const active = selected(from, to)
        if (!active && node.parent?.name === 'Document' && isDiagram(state, node)) return false
        const last = state.doc.lineAt(to)
        const begin = Math.max(line.number, state.doc.lineAt(viewport.from).number)
        const end = Math.min(last.number, state.doc.lineAt(viewport.to).number)
        for (let i = begin; i <= end; i++) {
          const classes = 'md-block' + (i === line.number ? ' md-block-start' : '') + (i === last.number ? ' md-block-end' : '')
          ranges.push(Decoration.line({ class: classes }).range(state.doc.line(i).from))
        }
        const markers = node.getChildren('CodeMark')
        for (const marker of markers) conceal(marker.from, marker.to, active)
        const info = node.getChild('CodeInfo')
        if (info) conceal(info.from, info.to, active)
        if (!active && line.number === begin) {
          const language = info ? state.sliceDoc(info.from, info.to).split(/\s/)[0] : ''
          const start = Math.min(to, line.to + 1)
          const stop = markers.length > 1 ? Math.max(start, last.from - 1) : to
          ranges.push(Decoration.widget({ widget: new CodeHeader(language, start, stop), side: -1 }).range(from))
        }
        return false
      } else if (name === 'CodeText') mark(from, to, 'code')
    },
  })
  return Decoration.set(ranges, true)
}
const refreshPreview = StateEffect.define<null>()
const live = ViewPlugin.fromClass(class {
  decorations: ReturnType<typeof decorate>
  composing = false
  frame = 0
  constructor(view: EditorView) { this.decorations = decorate(view) }
  update(update: ViewUpdate) {
    // 输入法持有候选文本时只移动已有标记，避免替换正在组词的 DOM。
    if (this.composing && update.view.hasFocus) {
      this.decorations = this.decorations.map(update.changes)
      return
    }
    if (update.focusChanged && !update.view.hasFocus) this.composing = false
    if (update.docChanged || update.selectionSet || update.focusChanged || update.viewportChanged ||
        foldedRanges(update.startState) !== foldedRanges(update.state) ||
        update.transactions.some(tr => tr.effects.some(effect => effect.is(refreshPreview))) ||
        syntaxTree(update.startState) !== syntaxTree(update.state)) this.decorations = decorate(update.view)
  }
  destroy() { cancelAnimationFrame(this.frame) }
}, {
  decorations: plugin => plugin.decorations,
  eventObservers: {
    compositionstart() {
      cancelAnimationFrame(this.frame)
      this.composing = true
    },
    compositionend(_, view) {
      this.frame = requestAnimationFrame(() => {
        this.composing = false
        view.dispatch({ effects: refreshPreview.of(null) })
      })
    },
  },
})

onMounted(() => {
  editor = new EditorView({
    parent: host.value,
    doc: props.modelValue,
    extensions: [
      markdown({ extensions: [GFM, tableBoundary, mathSyntax, inlineSyntax], addKeymap: false }), history(),
      codeFolding({ placeholderDOM: () => document.createElement('span') }),
      pairHandler, documentSearch, slashCommands,
      keymap.of([{ key: 'Escape', run: dismissTools }, { key: 'Backspace', run: deletePair },
        ...markdownShortcuts, ...markdownKeys, ...historyKeymap, ...defaultKeymap]),
      blockPreview, live, EditorView.lineWrapping, placeholder('开始写作…'),
      lock.of(EditorState.readOnly.of(props.readonly)),
      EditorView.contentAttributes.of({ 'aria-label': 'Markdown 正文', spellcheck: 'false' }),
      EditorView.updateListener.of(update => {
        if (update.docChanged) for (const job of uploads) job.pos = update.changes.mapPos(job.pos, -1)
        if (update.selectionSet || update.docChanged) dismissed = false
        if (update.selectionSet || update.docChanged || update.focusChanged || update.geometryChanged) scheduleTools()
        if (update.selectionSet || update.docChanged) {
          const row = update.state.doc.lineAt(update.state.selection.main.head)
          line.value = row.number - 1
          undoable.value = undoDepth(update.state) > 0
          redoable.value = redoDepth(update.state) > 0
        }
        if (update.docChanged) emit('update:modelValue', update.state.doc.toString())
      }),
      EditorView.domEventHandlers({
        paste(event) {
          if (!event.clipboardData?.files.length) return false
          event.preventDefault()
          addImages(event.clipboardData.files)
          return true
        },
        dragover(event) {
          if (!event.dataTransfer?.types.includes('Files')) return false
          event.preventDefault()
          event.dataTransfer.dropEffect = 'copy'
          return true
        },
        drop(event, view) {
          if (!event.dataTransfer?.files.length) return false
          event.preventDefault()
          const pos = view.posAtCoords({ x: event.clientX, y: event.clientY }, false)
          view.focus()
          addImages(event.dataTransfer.files, pos)
          return true
        },
        mousedown: event => {
          if (event.button !== 0 || !(event.target as Element).closest('[data-note-target]')) return false
          event.preventDefault()
          return true
        },
        scroll: (_, view) => {
          scheduleTools()
          const top = view.scrollDOM.scrollTop
          emit('position', top)
          const block = view.lineBlockAtHeight(top + 10)
          line.value = view.state.doc.lineAt(block.from).number - 1
        },
      }),
    ],
  })
  window.addEventListener('pointerup', finishSelection)
  window.addEventListener('pointercancel', finishSelection)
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
onBeforeUnmount(() => {
  cancelDescription()
  for (const job of uploads) job.controller.abort()
  window.removeEventListener('pointerup', finishSelection)
  window.removeEventListener('pointercancel', finishSelection)
  cancelAnimationFrame(frame)
  editor?.destroy()
})
</script>

<template>
  <Teleport to="body">
    <dialog ref="descriptionDialog" class="description" aria-label="编辑图片说明" @keydown.stop @close="cancelDescription">
      <form @submit.prevent="saveDescription">
        <strong>编辑图片说明</strong>
        <label>替代文字<input v-model="alternative" placeholder="描述图片内容，供读屏或加载失败时使用" /></label>
        <label>图片说明<input v-model="caption" placeholder="悬停和查看大图时显示" /></label>
        <label class="cover-choice"><input v-model="asCover" type="checkbox" />设为文章封面</label>
        <label v-if="remote" class="cover-choice">
          <input v-model="transfer" type="checkbox" :disabled="transferring" />转存到私人图库
        </label>
        <small v-if="transfer">按图片上传设置处理，仅替换当前引用。若已选为封面，封面同步更新。</small>
        <template v-if="transfer && transferError">
          <small role="alert">{{ transferError }} 原链接已保留。</small>
          <label>也可选择已下载的图片
            <input ref="replacement" type="file" accept="image/png,image/jpeg,image/gif,image/webp" :disabled="transferring" />
          </label>
        </template>
        <small>说明与替代文字仅影响本次引用。封面随笔记保存。</small>
        <footer>
          <button type="button" @click="descriptionDialog?.close()">取消</button>
          <button :disabled="transferring">{{ transferring ? '转存中…' : transfer ? '转存并保存' : '确定' }}</button>
        </footer>
      </form>
    </dialog>
  </Teleport>
  <div class="format-bar" role="group" aria-label="正文格式">
    <input ref="picker" hidden type="file" multiple accept="image/png,image/jpeg,image/gif,image/webp"
      @change="picker?.files?.length && addImages(picker.files)" />
    <button v-for="tool in tools" :key="tool.label" type="button" :aria-label="tool.label"
      :title="tool.shortcut ? tool.label + ' (' + tool.shortcut + ')' : tool.label"
      :disabled="readonly"
      @mousedown.prevent @click="applyFormat(tool.run)">
      <component :is="tool.icon" :size="16" />
    </button>
    <div class="history-tools" role="group" aria-label="编辑历史">
      <button type="button" aria-label="撤销" title="撤销 (Ctrl+Z)" :disabled="readonly || !undoable"
        @mousedown.prevent @click="applyFormat(undo)"><Undo2 :size="16" /></button>
      <button type="button" aria-label="重做" title="重做 (Ctrl+Y)" :disabled="readonly || !redoable"
        @mousedown.prevent @click="applyFormat(redo)"><Redo2 :size="16" /></button>
    </div>
  </div>
  <div class="live">
    <div v-if="uploading || uploadStatus" class="upload-status" role="status">
      {{ uploadStatus || '正在上传图片…' }}
      <button v-if="uploadStatus" aria-label="关闭图片提示" @click="uploadStatus = ''">×</button>
    </div>
    <div ref="host" class="editor-host" @pointerdown="dragging = true; placement = undefined" />
    <div ref="floating" class="selection-tools" role="group" aria-label="选区格式"
      :style="placement ?? { visibility: 'hidden' }" @mousedown.prevent>
      <button v-for="tool in selectionTools" :key="tool.label" type="button" tabindex="-1"
        :title="tool.label" :aria-label="tool.label" @click="applyFormat(tool.run)">
        <component :is="tool.icon" :size="16" />
      </button>
      <div v-for="group in toolGroups" :key="group.label" class="tool-group"
        @mouseenter="openGroup($event, group.label)" @mouseleave="groupOpen = ''">
        <button type="button" tabindex="-1" :aria-label="group.label" aria-haspopup="menu"
          :aria-expanded="groupOpen === group.label" @click="openGroup($event, group.label)">
          <component :is="group.icon" :size="16" /><ChevronDown :size="11" />
        </button>
        <div v-if="groupOpen === group.label" role="menu" :class="{ above: groupAbove }">
          <button v-for="option in group.options" :key="option.label" type="button" role="menuitem"
            tabindex="-1" @click="applyFormat(option.run)">
            <component :is="option.icon" :size="15" />{{ option.label }}
          </button>
        </div>
      </div>
      <button v-for="tool in trailingTools" :key="tool.label" type="button" tabindex="-1"
        :title="tool.label" :aria-label="tool.label" @click="applyFormat(tool.run)">
        <component :is="tool.icon" :size="16" />
      </button>
    </div>
  </div>
</template>

<style scoped>
.format-bar { container-type: inline-size; display: flex; align-items: center; flex-wrap: wrap; gap: 2px; margin: -8px 0 14px; padding-bottom: 7px; border-bottom: 1px solid var(--line); color: var(--muted); }
.format-bar button { padding: 7px; border: 0; background: transparent; color: inherit; border-radius: 5px; cursor: pointer; }
.format-bar button:hover:enabled { color: var(--accent); background: var(--accent-soft); }
.live :deep(.md-formula) { cursor: text; }
.live :deep(.md-formula .katex-display) { overflow-x: auto; padding-block: 4px; }
.live :deep(.md-formula p) { margin: 0; }
.format-bar button:disabled { opacity: .35; cursor: default; }
.history-tools { display: flex; flex: none; gap: 2px; margin-left: auto; }
@container (max-width: 455px) {
  .format-bar button { padding-inline: 4px; }
}
.live { position: relative; flex: 1; min-height: 0; min-width: 0; margin-left: -20px; }
.editor-host { height: 100%; }
.upload-status { position: absolute; top: 0; right: 0; z-index: 2; background: var(--surface); padding: 6px 10px; font-size: 13px; }
.selection-tools { position: absolute; display: flex; flex-wrap: wrap; width: max-content; max-width: 100%; gap: 2px; padding: 4px; border: 1px solid var(--line); border-radius: 8px; background: var(--bg); box-shadow: 0 3px 14px #0002; color: var(--ink); z-index: 1; }
.selection-tools button { display: flex; border: 0; padding: 7px; border-radius: 5px; background: transparent; color: inherit; cursor: pointer; }
.selection-tools button:hover { background: var(--accent-soft); color: var(--accent); }
.tool-group { position: relative; }
.tool-group button { align-items: center; }
.tool-group [role=menu] { position: absolute; right: 0; top: 100%; z-index: 2; display: grid; min-width: 104px; padding: 4px; border-radius: 8px; border: 1px solid var(--line); background: var(--bg); box-shadow: 0 3px 14px #0002; }
.tool-group [role=menu].above { top: auto; bottom: 100%; }
.tool-group [role=menuitem] { gap: 8px; font-size: 13px; white-space: nowrap; }
.live :deep(.cm-editor) { height: 100%; outline: none; }
.live :deep(.cm-tooltip-autocomplete) { background: var(--bg); color: var(--ink); border: 1px solid var(--line); border-radius: 9px; box-shadow: 0 6px 22px #0002; padding: 5px; }
.live :deep(.cm-tooltip-autocomplete > ul) { font: 14px/1.5 var(--sans); min-width: min(230px, 65vw); max-height: min(290px, 40vh); }
.live :deep(.cm-tooltip-autocomplete > ul > li) { padding: 6px 10px; border-radius: 5px; cursor: pointer; }
.live :deep(.cm-tooltip-autocomplete > ul > li:hover) { background: var(--surface); }
.live :deep(.cm-tooltip-autocomplete > ul > li[aria-selected=true]) { background: var(--accent-soft); color: var(--accent); }
.live :deep(.cm-completionDetail) { float: right; color: var(--muted); font: 12px/21px var(--mono); }
.live :deep(.cm-panels) { background: var(--surface); color: var(--ink); border-color: var(--line); margin-left: 20px; }
.live :deep(.cm-panel.cm-search) { padding: 6px 30px 6px 8px; font: 13px/2 var(--sans); }
.live :deep(.cm-search .cm-textfield) { width: min(180px, 95%); border: 1px solid var(--line); border-radius: 5px; padding: 4px 7px; color: inherit; background: var(--bg); }
.live :deep(.cm-search .cm-button) { background: transparent; border: none; color: var(--accent); padding: 4px 6px; cursor: pointer; border-radius: 4px; }
.live :deep(.cm-search .cm-button:hover) { background: var(--accent-soft); }
.live :deep(.cm-search label) { white-space: nowrap; }
.live :deep(.cm-search input[type=checkbox]) { accent-color: var(--accent); }
.live :deep(.cm-search button[name=close]) { color: inherit; cursor: pointer; }
.live :deep(.cm-scroller) { overflow: auto; font: 17px/1.95 var(--sans); }
.live :deep(.cm-content) { padding: 0 0 12vh 20px; caret-color: var(--accent); }
.live :deep(.cm-line) { padding: 0; }
.live :deep(.md-table-preview) { overflow-x: auto; padding-block: 14px; }
.live :deep(.md-table-preview table) { border-collapse: collapse; min-width: 55%; }
.live :deep(.md-table-preview :is(th,td)) { min-width: 80px; padding: 6px 12px; border: 1px solid var(--line); cursor: text; }
.live :deep(.md-table-preview th) { background: var(--surface); }
.live :deep(.md-table-preview :is(th,td):hover) { background: var(--accent-soft); }
.live :deep(.md-table-preview img) { max-width: 100%; height: auto; }
.live :deep(.cm-line.md-block) {
  background: var(--surface);
  color: var(--ink);
  font: 15px/1.75 var(--mono);
  padding-inline: 16px;
}
.live :deep(.md-block-start) { position: relative; border-radius: 10px 10px 0 0; padding-top: 8px; }
.live :deep(.md-block-end) { border-radius: 0 0 10px 10px; padding-bottom: 3px; }
.live :deep(.md-block-start.md-block-end) { border-radius: 10px; }
.live :deep(.md-block-start .note-code-header) { position: absolute; inset: 6px 12px auto 16px; pointer-events: none; }
.live :deep(.note-code-header button) { pointer-events: auto; }
.live :deep(.md-heading) { font-weight: 700; font-size: 1.1em; line-height: 1.55; padding: .4em 0; }
.live :deep(.md-h1) { font-size: 1.75em; }
.live :deep(.md-h2) { font-size: 1.4em; }
.live :deep(.md-h3) { font-size: 1.18em; }
.live :deep(.md-bold) { font-weight: 700; }
.live :deep(.md-italic) { font-style: italic; }
.live :deep(.md-strike) { text-decoration: line-through; }
.live :deep(.md-highlight) { background: #e4b73655; color: inherit; border-radius: 2px; }
.live :deep(.md-sup), .live :deep(.md-sub) { font-size: .78em; line-height: 0; vertical-align: super; }
.live :deep(.md-sub) { vertical-align: sub; }
.live :deep(.md-note-marker) { vertical-align: super; font-size: .78em; line-height: 0; color: var(--accent); }
.live :deep(.md-note-marker a) { color: inherit; cursor: pointer; text-decoration: underline; }
.live :deep(.md-footnotes.prose) { margin: 0; border: none; padding: 0; white-space: normal; }
.live :deep(.md-footnotes .footnote-item) { cursor: text; }
.live :deep(.md-container.prose) { padding: 2px 0; margin: 0; border: 0; cursor: text; }
.live :deep(.md-container.prose > *) { margin-block: 6px; }
.live :deep(.md-link) { color: var(--accent); text-decoration: underline; }
.live :deep(.image-frame) { display: inline-block; position: relative; max-width: 100%; vertical-align: middle; }
.live :deep(.image-description) { position: absolute; top: 4px; right: 4px; opacity: 0; pointer-events: none; white-space: nowrap; background: var(--bg); color: var(--ink); font: 12px/1.6 var(--sans); padding: 3px 8px; border: 1px solid var(--line); border-radius: 5px; cursor: pointer; }
.live :deep(.image-frame:is(:hover,:focus-within) .image-description) { opacity: 1; pointer-events: auto; }
.description { margin: auto; width: min(400px, 92vw); padding: 22px; background: var(--bg); color: var(--ink); border: 1px solid var(--line); border-radius: 12px; }
.description::backdrop { background: #1116; }
.description form, .description label { display: grid; gap: 12px; }
.description label { gap: 5px; font-size: 14px; }
.description .cover-choice { display: flex; align-items: center; accent-color: var(--accent); }
.description small { color: var(--muted); }
.description footer { display: flex; justify-content: flex-end; gap: 8px; }
.description input, .description button { color: inherit; background: var(--surface); border: 1px solid var(--line); border-radius: 6px; padding: 8px; font: inherit; min-width: 0; }
.description button { cursor: pointer; }
.description button:last-child { color: var(--accent); background: var(--accent-soft); }
.live :deep(.md-image) { display: block; max-width: 100%; height: auto; cursor: text; }
.live :deep(.image-resize) { position: absolute; right: 0; bottom: 0; width: 18px; height: 18px; cursor: ew-resize; touch-action: none; }
.live :deep(.image-frame:is(:hover,.resizing) .image-resize) { border: 3px solid var(--accent); border-width: 0 3px 3px 0; background: var(--bg); border-radius: 4px; }
.live :deep(.resizing::after) { content: attr(data-size); position: absolute; right: 22px; bottom: 2px; padding: 1px 6px; font: 12px/1.6 var(--sans); color: var(--ink); background: var(--bg); border-radius: 4px; pointer-events: none; }
.live :deep(.md-reference) { color: var(--accent); }
.live :deep([data-note-target]) { cursor: pointer; }
.live :deep(.md-code) { font: .92em var(--mono); background: var(--surface); }
.live :deep(.md-syntax) { color: var(--muted); font-weight: 400; }
.live :deep(.md-marker) { color: var(--accent); display: inline-block; position: relative; font-weight: 400; }
.live :deep(.md-bullet) { color: var(--muted); }
.live :deep(.md-task) { cursor: pointer; accent-color: var(--accent); margin: 0; vertical-align: middle; width: 1em; height: 1em; }
.live :deep(.md-fold) { position: relative; width: 18px; margin-left: -18px; height: 1em; padding: 0; border: 0; background: none; color: var(--muted); opacity: 0; cursor: pointer; }
.live :deep(.cm-line:hover .md-fold), .live :deep(.md-fold:focus-visible) { opacity: 1; }
.live :deep(.md-fold::before) { content: ''; display: inline-block; width: 6px; height: 6px; border: solid currentColor; border-width: 0 1.5px 1.5px 0; transform: rotate(-45deg); }
.live :deep(.md-fold[aria-expanded=true]::before) { transform: translateY(-2px) rotate(45deg); }
.live :deep(.md-marker::before) { content: attr(data-source); visibility: hidden; white-space: pre; }
.live :deep(.md-marker > span) { position: absolute; inset: 0; text-align: center; }
</style>
