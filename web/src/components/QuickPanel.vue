<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { FileText, Search, Terminal } from 'lucide-vue-next'

type Note = { title: string, source: string }
const props = defineProps<{ notes: Note[], recent: string[], commands: { title: string, run: () => void }[] }>()
const emit = defineEmits<{ open: [path: string], execute: [] }>()
const dialog = ref<HTMLDialogElement>()
const input = ref<HTMLInputElement>()
const query = ref('')
const visible = ref(false)
const index = ref(0)
const commandMode = computed(() => query.value.startsWith('>'))
const entries = computed(() => {
  if (!visible.value) return []
  const words = query.value.replace(/^>/, '').trim().toLowerCase().split(/\s+/)
  const matches = (value: string) => words.every(word => value.toLowerCase().includes(word))
  if (commandMode.value) return props.commands.filter(c => matches(c.title)).map(c => ({ ...c, source: '' }))
  const rank = new Map(props.recent.map((path, i) => [path, i]))
  return props.notes.filter(n => matches(n.title + ' ' + n.source))
    .sort((a, b) => (rank.get(a.source) ?? Infinity) - (rank.get(b.source) ?? Infinity))
    .map(n => ({ title: n.title, source: n.source, run: () => emit('open', n.source) }))
})
function show() {
  if (document.querySelector('dialog[open]')) return
  query.value = ''
  visible.value = true
  index.value = 0
  dialog.value?.showModal()
  input.value?.focus()
}
defineExpose({ show })
function shortcut(event: KeyboardEvent) {
  if (event.isComposing || event.altKey || event.shiftKey || !(event.ctrlKey || event.metaKey) ||
      event.key.toLowerCase() !== 'k' || document.querySelector('dialog[open]')) return
  event.preventDefault()
  show()
}
onMounted(() => window.addEventListener('keydown', shortcut, true))
onUnmounted(() => window.removeEventListener('keydown', shortcut, true))
function choose(i: number) {
  const entry = entries.value[i]
  if (!entry) return
  dialog.value?.close()
  emit('execute')
  entry.run()
}
function keydown(event: KeyboardEvent) {
  if (event.isComposing) return
  if (event.key === 'Enter') {
    event.preventDefault()
    choose(index.value)
  } else if (['ArrowDown', 'ArrowUp'].includes(event.key)) {
    event.preventDefault()
    const count = entries.value.length
    if (count) index.value = (index.value + (event.key === 'ArrowDown' ? 1 : -1) + count) % count
  }
}
watch(query, () => { index.value = 0 })
watch([index, query], async () => {
  await nextTick()
  dialog.value?.querySelector('[aria-selected=true]')?.scrollIntoView({ block: 'nearest' })
})
function switchMode() {
  query.value = commandMode.value ? '' : '>'
  input.value?.focus()
}
</script>

<template>
  <dialog ref="dialog" class="quick" aria-label="快捷面板" @close="visible = false" @click.self="dialog?.close()">
    <div class="input-row">
      <Search :size="18" />
      <input ref="input" v-model="query" autofocus autocomplete="off" role="combobox" aria-label="查找笔记或命令"
        aria-controls="quick-options" aria-expanded="true" :aria-activedescendant="entries[index] ? 'quick-' + index : undefined"
        placeholder="搜索标题或路径，输入 > 查找命令" @keydown="keydown" />
      <button @click="switchMode">{{ commandMode ? '笔记' : '命令' }}</button>
    </div>
    <div id="quick-options" role="listbox" aria-label="搜索结果">
      <div v-for="(entry, i) in entries" :id="'quick-' + i" :key="entry.source || entry.title"
        role="option" :aria-selected="index === i" @click="choose(i)">
        <FileText v-if="entry.source" :size="16" /><Terminal v-else :size="16" />
        <span>{{ entry.title }}<small v-if="entry.source">{{ entry.source }}</small></span>
      </div>
      <p v-if="!entries.length">{{ commandMode ? '没有匹配的命令' : '没有匹配的笔记' }}</p>
    </div>
    <footer>↑ ↓ 选择　 Enter 确认　 Esc 关闭</footer>
  </dialog>
</template>

<style scoped>
dialog.quick { padding: 0; width: min(560px, 94vw); margin: 12vh auto auto; }
.input-row, [role=option] { display: flex; align-items: center; gap: 12px; }
.input-row { padding: 12px 16px; border-bottom: 1px solid var(--line); }
input { flex: 1; min-width: 0; border: none; outline: none; background: transparent; color: inherit; font: inherit; }
button { padding: 5px 9px; border-radius: 5px; border: none; background: var(--accent-soft); color: var(--accent); cursor: pointer; }
[role=listbox] { padding: 6px; overflow: auto; max-height: 52vh; }
[role=option] { padding: 9px 12px; border-radius: 6px; font-size: 14px; cursor: pointer; }
[role=option]:hover { background: var(--surface); }
[role=option][aria-selected=true] { color: var(--accent); background: var(--accent-soft); }
span { min-width: 0; overflow-wrap: anywhere; }
svg { flex: none; }
small, footer, p { color: var(--muted); font-size: 12px; }
small { display: block; margin-top: 3px; }
footer, p { padding: 10px 16px; }
footer { border-top: 1px solid var(--line); }
</style>
