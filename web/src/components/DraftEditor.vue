<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import LiveMarkdown from './LiveMarkdown.vue'
import NotePreview from './NotePreview.vue'
import type { DraftCache, LocalDraft } from '../lib/draftCache'
import { Lock, Save, Star, BookOpen, PenLine, Settings } from 'lucide-vue-next'

const props = defineProps<{ cache: DraftCache, recovered?: LocalDraft, modifiedAt?: number, folder: string, refreshing: boolean, external?: boolean, active: boolean, initial?: { title: string, source: string, body: string, revision: string, mediaId?: string, cover?: string }, favorite: boolean, saving: boolean, position?: number }>()
const emit = defineEmits<{ facets: [], favorite: [], discard: [], position: [value: number], finish: [source: string], saved: [source: string, title: string, body: string, modifiedAt: number, cover: string], label: [title: string], changed: [dirty: boolean] }>()
const titleField = ref<HTMLInputElement>()
const textField = ref<InstanceType<typeof LiveMarkdown>>()
const reading = ref(false)
const title = ref(props.recovered?.title ?? props.initial?.title ?? '')
const body = ref(props.recovered?.body ?? props.initial?.body ?? '')
let savedCover = props.initial?.cover ?? ''
const cover = ref(props.recovered?.cover ?? savedCover)
const source = ref(props.initial?.source ?? '')
const dirty = ref(!!props.recovered)
const pending = ref(false)
const leaving = ref(false)
const conflict = ref(false)
const conflictMessage = '文件已被更改，请将您的版本与文件内容进行比较，或用您的更改覆盖文件内容。'
const error = ref('')
let revision = props.initial?.revision
let timer: number | undefined
let writing: Promise<void> | undefined
const cacheId = props.recovered?.id ?? crypto.randomUUID?.() ?? String(Math.random())
let creationId = props.recovered?.creationId ?? crypto.randomUUID?.()
const mediaId = ref(props.initial?.mediaId ?? creationId)
let baseTime = props.recovered?.modifiedAt ?? props.modifiedAt
let backupTimer: number | undefined
let retry = 0
let disposed = false

function backup() {
  clearTimeout(backupTimer)
  backupTimer = undefined
  if (!dirty.value) return
  void props.cache.update(cacheId, {
    id: cacheId, source: source.value, folder: props.folder, title: title.value, body: body.value,
    modifiedAt: baseTime, creationId, time: Date.now(), cover: cover.value,
  })
}
function clearBackup() {
  clearTimeout(backupTimer)
  backupTimer = undefined
  void props.cache.update(cacheId)
}
function schedule(delay = 2000) {
  clearTimeout(timer)
  if (!disposed && !conflict.value && dirty.value) timer = window.setTimeout(save, delay)
}
function transientFailure() {
  if (conflict.value || (!revision && !creationId)) {
    error.value = '保存结果未确认，请检查文件后重试。'
    return
  }
  error.value = '保存暂时失败，正在等待重试。'
  schedule(Math.min(30000, 3000 * 2 ** retry++))
}
function resume() {
  if (retry && !pending.value) schedule(0)
}
function visibility() {
  if (document.hidden) backup()
  else resume()
}

watch(title, value => emit('label', value.trim() || '未命名'))
watch(dirty, value => emit('changed', value))
const preview = ref<HTMLElement>()
defineExpose({ finish, title, body, cover, reading, preview, textField, clearBackup })
watch(() => props.external, changed => {
  if (changed && dirty.value) {
    clearTimeout(timer)
    conflict.value = true
    error.value = conflictMessage
  }
}, { immediate: true })
watch([title, body, cover], () => {
  const first = !dirty.value
  dirty.value = true
  if (first) backup()
  else backupTimer ??= window.setTimeout(backup, 120)
  if (!conflict.value) {
    if (!retry) error.value = ''
    schedule()
  }
}, { flush: 'sync' })

async function write(mode: 'save' | 'overwrite' | 'copy' = 'save') {
  const image = cover.value
  const snapshot = { title: title.value, body: body.value, revision, folder: props.folder,
    cover: (mode === 'copy' ? '' : savedCover) === image ? undefined : image,
    accountId: props.cache.owner, creationId: mode === 'copy' || !revision ? creationId : undefined }
  pending.value = true
  error.value = ''
  try {
    if (mode === 'copy') snapshot.revision = undefined
    if (mode === 'overwrite') {
      // 仅本次覆盖使用最新版本，保留磁盘上的元数据和写入期间的冲突检查。
      const current = await fetch('/api/library/edit', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify({ source: source.value }),
      })
      if (!current.ok) {
        error.value = '无法读取原私人笔记，未覆盖。'
        return
      }
      const latest = await current.json()
      if (!latest.revision) throw new Error()
      snapshot.revision = latest.revision
    }
    const response = await fetch('/api/library/drafts', {
      method: 'POST',
      signal: AbortSignal.timeout(20000),
      headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify(snapshot),
    })
    if (!response.ok) {
      if (response.status >= 500 || response.status === 408 || response.status === 429) {
        transientFailure()
        return
      }
      retry = 0
      if (response.status === 409 && source.value) conflict.value = true
      error.value = response.status === 409 ? conflictMessage
        : response.status === 401 ? '登录已过期，请先复制当前内容。' : '保存失败，请检查标题和目录后重试。'
      return
    }
    const data = await response.json()
    retry = 0
    baseTime = data.modifiedAt
    mediaId.value = data.mediaId ?? mediaId.value
    creationId = crypto.randomUUID?.()
    conflict.value = false
    source.value = data.source
    revision = data.revision
    savedCover = image
    emit('saved', data.source, snapshot.title.trim() || '未命名', snapshot.body, data.modifiedAt, image)
    dirty.value = title.value !== snapshot.title || body.value !== snapshot.body || cover.value !== image
    if (dirty.value) {
      backup()
      schedule()
    } else clearBackup()
  } catch {
    transientFailure()
  } finally {
    pending.value = false
    writing = undefined
  }
}
async function save() {
  clearTimeout(timer)
  if (writing) await writing
  if (disposed || conflict.value || !dirty.value) return
  if (!revision && !title.value.trim() && !body.value.trim() && !cover.value) {
    retry = 0
    error.value = ''
    dirty.value = false
    clearBackup()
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
function resolveConflict(mode: 'overwrite' | 'copy') {
  if (!conflict.value || pending.value || props.refreshing) return
  clearTimeout(timer)
  writing = write(mode)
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
    backup()
    event.preventDefault()
    event.returnValue = true
  }
}
onMounted(() => {
  if (props.recovered) {
    backup()
    schedule()
  } else if (!props.initial) titleField.value?.focus()
  window.addEventListener('online', resume)
  window.addEventListener('pagehide', backup)
  document.addEventListener('visibilitychange', visibility)
  window.addEventListener('keydown', shortcut)
  window.addEventListener('beforeunload', warn)
})
onUnmounted(() => {
  disposed = true
  if (backupTimer !== undefined) backup()
  props.cache.release(cacheId)
  window.removeEventListener('online', resume)
  window.removeEventListener('pagehide', backup)
  document.removeEventListener('visibilitychange', visibility)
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
      <button v-if="source" :disabled="saving" :aria-pressed="favorite" :title="favorite ? '取消收藏' : '收藏'" @click="emit('favorite')">
        <Star :fill="favorite ? 'currentColor' : 'none'" />
      </button>
      <button @click="reading = !reading">
        <PenLine v-if="reading" /><BookOpen v-else />{{ reading ? '编辑' : '阅读' }}
      </button>
      <button aria-label="设置" aria-haspopup="dialog" title="设置" @click="emit('facets')">
        <Settings />
      </button>
      <button v-if="conflict" class="save-action" :disabled="refreshing || pending" @click="resolveConflict('copy')">另存为副本</button>
      <button v-else class="save-action" :disabled="pending || !dirty" title="保存 (Ctrl+S)" @click="save">
        <Save />{{ pending ? '保存中…' : dirty || !source ? '保存' : '已保存' }}
      </button>
    </header>
    <p v-if="conflict || error" role="alert">
      <span>{{ error || (pending ? '正在保存…' : conflictMessage) }}</span>
      <button :disabled="refreshing || pending" @click="emit('discard')">放弃更改</button>
      <button v-if="conflict" :disabled="refreshing || pending" @click="resolveConflict('overwrite')">覆盖</button>
    </p>
    <div v-show="reading" ref="preview" class="page preview">
      <h1>{{ title || '未命名' }}</h1>
      <NotePreview v-if="reading" :body="body" :editable="!leaving" @task="textField?.toggleTask($event)" />
    </div>
    <div v-show="!reading" class="page">
      <input ref="titleField" v-model="title" :readonly="leaving" placeholder="未命名" aria-label="笔记标题"
        maxlength="255" @keydown.enter="enterBody" />
      <LiveMarkdown ref="textField" v-model="body" :readonly="leaving" :position="position"
        :owner="cache.owner" :media-id="mediaId" v-model:cover="cover"
        @position="emit('position', $event)" />
    </div>
    <footer>
      <template v-if="cover">
        <img :src="cover.includes('/') ? cover : '/covers/' + cover" referrerpolicy="no-referrer" alt="文章封面" />
        <button v-if="!reading" :disabled="leaving" @click="cover = ''">移除封面</button>
      </template>
      <span>{{ body.length }} 字符</span>
    </footer>
  </div>
</template>

<style scoped>
.writer { flex: 1; min-height: 0; min-width: 0; display: flex; flex-direction: column; background: var(--bg); color: var(--ink); font-size: 14px; }
header, button, small, p { display: flex; align-items: center; gap: 7px; }
header { padding: 3px 14px; border-bottom: 1px solid var(--line); }
.save-action { box-sizing: border-box; flex: 0 0 calc(5em + 24px); justify-content: center; white-space: nowrap; }
header span { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; color: var(--muted); }
small { color: var(--accent); margin-inline: 8px; }
svg { width: 16px; height: 16px; }
button { color: inherit; cursor: pointer; padding: 9px; background: none; border: 0; border-radius: 6px; }
button:hover { background: var(--surface); }
button:disabled { cursor: default; color: var(--muted); }
.page { width: min(820px, 88%); margin: 0 auto; padding-top: clamp(20px, 4vh, 48px); flex: 1; display: flex; flex-direction: column; min-height: 0; }
.preview { display: block; overflow: auto; overflow-wrap: anywhere; }
.preview h1 { font: 700 32px/1.5 var(--serif); }
input { width: 100%; color: inherit; background: transparent; border: 0; padding: 0; outline: none; caret-color: var(--accent); }
input { font: 700 34px/1.5 var(--serif); margin-bottom: 20px; }
footer { display: flex; align-items: center; gap: 8px; color: var(--muted); padding: 10px 24px; font-size: 12px; }
footer img { width: 44px; height: 26px; border-radius: 4px; object-fit: cover; }
footer span { margin-left: auto; }
p span { flex: 1 1 180px; }
p button { color: var(--accent); }
p button:hover:enabled { background: var(--accent-soft); }
p { display: flex; flex-wrap: wrap; align-items: center; margin: 0; padding: 6px 18px; background: var(--surface); }
</style>
