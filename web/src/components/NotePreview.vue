<script setup lang="ts">
import { ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import tasks from 'markdown-it-task-lists'
import DOMPurify from 'dompurify'
import '../reader.css'

const props = defineProps<{ body: string }>()
const host = ref<HTMLElement>()
const renderer = new MarkdownIt({ html: false, linkify: false }).use(tasks)
watch([host, () => props.body], ([element, body]) => {
  if (!element) return
  const fragment = DOMPurify.sanitize(renderer.render(body), { RETURN_DOM_FRAGMENT: true })
  if (fragment) element.replaceChildren(fragment)
}, { flush: 'post' })
</script>

<template><div ref="host" class="prose" /></template>
