<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { Lock, Save } from 'lucide-vue-next'

const props = defineProps<{ folder: string, active: boolean }>()
const emit = defineEmits<{ finish: [source: string], saved: [source: string, title: string, body: string], label: [title: string], changed: [dirty: boolean] }>()
const titleField = ref<HTMLInputElement>()
const textField = ref<HTMLTextAreaElement>()
const title = ref('')
const body = ref('')
const source = ref('')
const dirty = ref(false)
const pending = ref(false)
const leaving = ref(false)
const conflict = ref(false)
const error = ref('')
let revision: string | undefined
let timer: number | undefined
let writing: Promise<void> | undefined

watch(title, value => emit('label', value.trim() || '未命名'))
watch(dirty, value => emit('changed', value))
defineExpose({ finish })
watch([title, body], () => {
  dirty.value = true
  clearTimeout(timer)
  if (!error.value) timer = window.setTimeout(save, 2000)
}, { flush: 'sync' })

async function write() {
  const snapshot = { title: title.value, body: body.value, revision, folder: props.folder }
  pending.value = true
  error.value = ''
  try {
    const response = await fetch('/api/library/drafts', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify(snapshot),
    })
    if (!response.ok) {
      conflict.value = response.status === 409
      error.value = conflict.value ? '文件已变化，已停止覆盖。可将当前内容另存为副本。'
        : response.status === 401 ? '登录已过期，请先复制当前内容。' : '保存失败，请检查标题和目录后重试。'
      return
    }
    const data = await response.json()
    source.value = data.source
    revision = data.revision
    emit('saved', data.source, snapshot.title.trim() || '未命名', snapshot.body)
    dirty.value = title.value !== snapshot.title || body.value !== snapshot.body
  } catch {
    error.value = '暂时无法确认保存结果，请保留当前内容。'
  } finally {
    pending.value = false
    writing = undefined
  }
}
async function save() {
  clearTimeout(timer)
  if (writing) await writing
  if (conflict.value || !dirty.value) return
  if (!revision && !title.value.trim() && !body.value.trim()) {
    dirty.value = false
    return
  }
  writing ??= write()
  await writing
}
async function finish() {
  leaving.value = true
  await save()
  if (!dirty.value && !error.value) emit('finish', source.value)
  leaving.value = false
}
function copy() {
  revision = undefined
  conflict.value = false
  save()
}
function enterBody(event: KeyboardEvent) {
  if (event.isComposing) return
  event.preventDefault()
  textField.value?.focus()
}
function shortcut(event: KeyboardEvent) {
  if (props.active && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    save()
  }
}
function warn(event: BeforeUnloadEvent) {
  if (dirty.value || pending.value) {
    event.preventDefault()
    event.returnValue = true
  }
}
onMounted(() => {
  titleField.value?.focus()
  window.addEventListener('keydown', shortcut)
  window.addEventListener('beforeunload', warn)
})
onUnmounted(() => {
  clearTimeout(timer)
  window.removeEventListener('keydown', shortcut)
  window.removeEventListener('beforeunload', warn)
})
</script>

<template>
  <div class="writer">
    <header>
      <span>{{ source || (folder === '/' ? '根目录' : folder) }}</span>
      <small><Lock />私人</small>
      <button v-if="conflict" @click="copy">另存副本</button>
      <button v-else :disabled="pending || !dirty" title="保存 (Ctrl+S)" @click="save">
        <Save />{{ pending ? '保存中…' : dirty || !source ? '保存' : '已保存' }}
      </button>
    </header>
    <p v-if="error" role="alert">{{ error }}
      <button @click="emit('finish', source)">放弃未保存的修改</button>
    </p>
    <div class="page">
      <input ref="titleField" v-model="title" :readonly="leaving" placeholder="未命名" aria-label="笔记标题"
        maxlength="255" @keydown.enter="enterBody" />
      <textarea ref="textField" v-model="body" :readonly="leaving" aria-label="Markdown 正文"
        placeholder="开始写作…" spellcheck="false" />
    </div>
    <footer>{{ body.length }} 字符</footer>
  </div>
</template>

<style scoped>
.writer { flex: 1; min-height: 0; min-width: 0; display: flex; flex-direction: column; background: var(--bg); color: var(--ink); font-size: 14px; }
header, button, small, p { display: flex; align-items: center; gap: 7px; }
header { padding: 3px 14px; border-bottom: 1px solid var(--line); }
header span { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; color: var(--muted); }
small { color: var(--accent); margin-inline: 8px; }
svg { width: 16px; height: 16px; }
button { color: inherit; cursor: pointer; padding: 9px; background: none; border: 0; border-radius: 6px; }
button:hover { background: var(--surface); }
button:disabled { cursor: default; color: var(--muted); }
.page { width: min(820px, 88%); margin: 0 auto; padding-top: clamp(20px, 4vh, 48px); flex: 1; display: flex; flex-direction: column; min-height: 0; }
input, textarea { width: 100%; color: inherit; background: transparent; border: 0; padding: 0; outline: none; caret-color: var(--accent); }
input { font: 700 34px/1.5 var(--serif); margin-bottom: 20px; }
textarea { resize: none; flex: 1; font: 17px/1.95 var(--sans); padding-bottom: 12vh; }
footer { color: var(--muted); padding: 10px 24px; font-size: 12px; text-align: right; }
p { margin: 0; padding: 6px 18px; background: var(--surface); }
</style>
