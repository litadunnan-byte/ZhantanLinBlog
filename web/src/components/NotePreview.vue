<script setup lang="ts">
import { ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import tasks from 'markdown-it-task-lists'
import DOMPurify from 'dompurify'
import '../reader.css'

const props = defineProps<{ body: string }>()
const host = ref<HTMLElement>()
const renderer = new MarkdownIt({ html: false, linkify: false }).use(tasks)
function renderReferences(fragment: DocumentFragment) {
  const walker = document.createTreeWalker(fragment, NodeFilter.SHOW_TEXT)
  const texts: Text[] = []
  while (walker.nextNode()) {
    const text = walker.currentNode as Text
    if (text.data.includes('[') && !text.parentElement?.closest('a, code, pre')) texts.push(text)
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
    renderReferences(fragment)
    element.replaceChildren(fragment)
  }
}, { flush: 'post' })
</script>

<template><div ref="host" class="prose" /></template>

<style scoped>
.prose :deep(.note-reference) { color: var(--accent); }
.prose :deep(button.note-reference) { font: inherit; border: 0; padding: 0; background: none; text-decoration: underline; cursor: pointer; }
</style>
