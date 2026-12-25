<script setup lang="ts">
import { ref, watch } from 'vue'
import { createMarkdown } from '../lib/createMarkdown'
import { drawDiagrams } from '../lib/diagrams'
import { applyImageWidth } from '../lib/imageWidth'
import DOMPurify from 'dompurify'
import '../reader.css'
import { codeHeader } from '../lib/codeHeader'
import ImageViewer from './ImageViewer.vue'

const props = defineProps<{ body: string, editable?: boolean }>()
const emit = defineEmits<{ task: [line: number] }>()
const host = ref<HTMLElement>()
const viewer = ref<InstanceType<typeof ImageViewer>>()
function viewImage(event: MouseEvent | KeyboardEvent) {
  const image = event.target
  if (!(image instanceof HTMLImageElement) || !host.value || event.ctrlKey || event.metaKey) return
  event.preventDefault()
  event.stopPropagation()
  viewer.value?.open(image, [...host.value.querySelectorAll('img')])
}
function followFootnote(event: MouseEvent) {
  const link = (event.target as Element).closest<HTMLAnchorElement>('.footnote-ref a, a.footnote-backref')
  if (!link || !host.value) return
  event.preventDefault()
  const target = host.value.querySelector<HTMLElement>('#' + CSS.escape(link.hash.slice(1)))
  if (!target) return
  for (const details of host.value.querySelectorAll('details')) if (details.contains(target)) details.open = true
  target.scrollIntoView({ block: 'center' })
  target.tabIndex = -1
  target.focus({ preventScroll: true })
}
const renderer = createMarkdown()
renderer.renderer.rules.list_item_open = (tokens, i, options, _, self) => {
  const token = tokens[i]
  if (token.map) token.attrSet('data-line', String(token.map[0]))
  return self.renderToken(tokens, i, options)
}
const collapsed = new Set<number>()
function prepareLists(fragment: DocumentFragment) {
  for (const item of fragment.querySelectorAll<HTMLElement>('li[data-line]')) {
    const index = Number(item.dataset.line)
    const box = item.querySelector<HTMLInputElement>(':scope > input.task-list-item-checkbox, :scope > p > input.task-list-item-checkbox')
    if (box && props.editable) {
      box.disabled = false
      box.setAttribute('aria-label', '切换任务完成状态')
      box.onchange = () => emit('task', index)
    }
    const children = item.querySelectorAll<HTMLElement>(':scope > ul, :scope > ol')
    if (!children.length) continue
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'list-fold'
    function render() {
      const folded = collapsed.has(index)
      button.setAttribute('aria-expanded', String(!folded))
      button.setAttribute('aria-label', folded ? '展开子列表' : '收起子列表')
      children.forEach(child => { child.hidden = folded })
    }
    button.onclick = () => {
      if (!collapsed.delete(index)) collapsed.add(index)
      render()
    }
    render()
    item.prepend(button)
  }
}
function renderReferences(fragment: DocumentFragment) {
  const walker = document.createTreeWalker(fragment, NodeFilter.SHOW_TEXT)
  const texts: Text[] = []
  while (walker.nextNode()) {
    const text = walker.currentNode as Text
    if (text.data.includes('[') && !text.parentElement?.closest('a, code, pre, .katex')) texts.push(text)
  }
  for (const text of texts) {
    const parts = document.createDocumentFragment()
    let offset = 0
    for (const match of text.data.matchAll(/\[\[([^\[\]\n]+)\]\]|\[([^\[\]\n]+)\]/g)) {
      const wiki = match[1]
      const ref = document.createElement(wiki ? 'button' : 'span')
      ref.className = 'note-reference'
      if (wiki) {
        ref.dataset.noteTarget = wiki
        ref.title = wiki.split('|')[0]
      }
      ref.textContent = wiki ? wiki.split('|').pop() || wiki : match[2]
      parts.append(text.data.slice(offset, match.index), ref)
      offset = match.index + match[0].length
    }
    if (offset) {
      parts.append(text.data.slice(offset))
      text.replaceWith(parts)
    }
  }
}
watch([host, () => props.body], ([element, body]) => {
  if (!element) return
  const fragment = DOMPurify.sanitize(renderer.render(body), { RETURN_DOM_FRAGMENT: true })
  if (fragment) {
    fragment.querySelectorAll('img').forEach(img => {
      applyImageWidth(img)
      img.loading = 'lazy'
      img.tabIndex = 0
      img.setAttribute('role', 'button')
      img.setAttribute('aria-label', '查看图片 ' + img.alt)
    })
    renderReferences(fragment)
    prepareLists(fragment)
    for (const code of fragment.querySelectorAll('pre > code')) {
      const language = [...code.classList].find(name => name.startsWith('language-'))?.slice(9) ?? ''
      const block = document.createElement('div')
      block.className = 'note-code-block'
      const pre = code.parentElement!
      if (language.toLowerCase() === 'mermaid') {
        pre.className = 'diagram'
        continue
      }
      pre.replaceWith(block)
      block.append(codeHeader(language, () => (code.textContent ?? '').replace(/\n$/, '')), pre)
    }
    element.replaceChildren(fragment)
    void drawDiagrams(element)
  }
}, { flush: 'post' })
</script>

<template>
  <div ref="host" class="prose" @click="followFootnote($event); viewImage($event)" @keydown.enter="viewImage" @keydown.space="viewImage" />
  <Teleport to="body"><ImageViewer ref="viewer" /></Teleport>
</template>

<style scoped>
.prose :deep(img) { cursor: zoom-in; }
.prose :deep(.note-code-block) { margin: 1em 0; padding: 8px 16px 14px; background: var(--surface); border-radius: 10px; }
.prose :deep(.note-code-block pre) { margin: 6px 0 0; overflow-x: auto; }
.prose :deep(.note-code-block pre code) { font: 15px/1.75 var(--mono); padding: 0; background: transparent; }
.prose :deep(li) { position: relative; }
.prose :deep(li::marker) { color: var(--muted); }
.prose :deep(ul > li.task-list-item) { list-style: none; }
.prose :deep(.task-list-item-checkbox) { accent-color: var(--accent); margin: 0; }
.prose :deep(.task-list-item-checkbox:enabled) { cursor: pointer; }
.prose :deep(.list-fold) { position: absolute; left: -40px; top: 0; width: 18px; height: 1.95em; font-size: inherit; border: 0; padding: 0; background: none; color: var(--muted); opacity: 0; cursor: pointer; }
.prose :deep(li:hover:not(:has(ul:hover, ol:hover)) > .list-fold), .prose :deep(.list-fold:focus-visible) { opacity: 1; }
.prose :deep(.list-fold::before) { content: ''; display: inline-block; width: 6px; height: 6px; border: solid currentColor; border-width: 0 1.5px 1.5px 0; transform: rotate(-45deg); }
.prose :deep(.list-fold[aria-expanded=true]::before) { transform: translateY(-2px) rotate(45deg); }
.prose :deep(.note-reference) { color: var(--accent); }
.prose :deep(button.note-reference) { font: inherit; border: 0; padding: 0; background: none; text-decoration: underline; cursor: pointer; }
</style>
