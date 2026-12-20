<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { originalImage } from '../lib/imageUpload'

type Reference = { path: string, kind: string, trash: boolean }
type Item = { url: string, size: number, originalSize: number, modifiedAt: number, references: Reference[] }
type Draft = { path: string, body: string, cover?: string, active: boolean }
const props = defineProps<{ owner: number, canInsert: boolean, drafts: () => Promise<Draft[]> }>()
const emit = defineEmits<{ insert: [url: string], jump: [path: string] }>()
const dialog = ref<HTMLDialogElement>()
const confirmation = ref<HTMLDialogElement>()
const phrase = ref('')
const busy = ref(false)
const warning = ref('')
const checked = ref<string[]>([])
const items = shallowRef<Item[]>([])
const selected = ref<Item>()
const message = ref('')
const page = ref(0)
const count = 24
const filter = ref('全部')
const filters = ['全部', '已引用', '无引用']
const filtered = computed(() => items.value.filter(item => filter.value === '全部' ||
  (filter.value === '已引用') === !!item.references.length))
const visible = computed(() => filtered.value.slice(page.value * count, (page.value + 1) * count))
const chosen = computed(() => {
  const urls = new Set(checked.value)
  return items.value.filter(item => urls.has(item.url) && !item.references.length)
})
const total = computed(() => chosen.value.reduce((sum, item) => sum + item.size + item.originalSize, 0))
function bytes(size: number) {
  return size < 1024 ? size + ' B' : size < 1048576 ? (size / 1024).toFixed(1) + ' KB' : (size / 1048576).toFixed(2) + ' MB'
}
function showPage(index: number) {
  page.value = index
  selected.value = visible.value[0]
}
function switchFilter(value: string) {
  filter.value = value
  checked.value = []
  showPage(0)
}
let request: AbortController | undefined
function clear() {
  request?.abort()
  items.value = []
  selected.value = undefined
  checked.value = []
}
function localReferences(drafts: Draft[]) {
  const refs = new Map<string, Reference[]>()
  for (const draft of drafts) {
    const text = (draft.body + '\n' + (draft.cover ?? '')).replace(/%([a-f\d]{2})/gi,
      (_, hex) => String.fromCharCode(parseInt(hex, 16)))
    for (const match of text.matchAll(/\/api\/library\/images\/\d+\/[\da-f-]{36}\/[\da-f-]{36}/g)) {
      const key = match[0]
      const list = refs.get(key) ?? []
      if (!list.some(r => r.path === draft.path))
        list.push({ path: draft.path, kind: draft.active ? '编辑中' : '本机草稿', trash: false })
      refs.set(key, list)
    }
  }
  return refs
}
async function open() {
  clear()
  warning.value = ''
  const controller = request = new AbortController()
  if (!dialog.value?.open) dialog.value?.showModal()
  message.value = '正在检查图片引用…'
  try {
    const response = await fetch('/api/library/images?accountId=' + props.owner, { signal: controller.signal })
    if (!response.ok) throw new Error()
    const list: Item[] = await response.json()
    if (controller.signal.aborted) return
    let local = new Map<string, Reference[]>()
    try { local = localReferences(await props.drafts()) }
    catch {
      if (controller.signal.aborted) return
      warning.value = '无法完整检查本机草稿，已禁用清理。'
    }
    if (controller.signal.aborted) return
    for (const item of list) {
      if (!Array.isArray(item.references)) throw new Error()
      for (const ref of local.get(item.url.split('.')[0]) ?? []) {
        if (!item.references.some(r => !r.trash && r.path === ref.path)) item.references.push(ref)
      }
    }
    items.value = list
    switchFilter('全部')
    message.value = list.length ? '' : '暂无图片，上传本地图片后可在这里查看。'
  } catch {
    if (!controller.signal.aborted) message.value = '无法读取图库或引用，请检查登录状态和后端服务。'
  }
}
function jump(path: string) {
  dialog.value?.close()
  emit('jump', path)
}
function insert() {
  if (!selected.value || !props.canInsert) return
  dialog.value?.close()
  emit('insert', selected.value.url)
}
async function cleanup() {
  if (busy.value || warning.value || phrase.value !== '永久删除' || !chosen.value.length) return
  busy.value = true
  const batch = chosen.value
  let result = ''
  try {
    const local = localReferences(await props.drafts())
    if (batch.some(item => local.has(item.url.split('.')[0]))) {
      result = '本机草稿已引用所选图片，未删除。'
    } else {
      const response = await fetch('/api/library/images/cleanup', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify({ accountId: props.owner, confirmation: phrase.value,
          items: batch.map(({ url, size, originalSize, modifiedAt }) => ({ url, size, originalSize, modifiedAt })) }),
      })
      if (response.status === 409) result = '图片或引用已变化，整批未删除。'
      else if (response.status !== 204) throw new Error()
      else result = '已清理 ' + batch.length + ' 张图片。'
    }
  } catch { result = '无法确认清理结果，请重新核对图库。' }
  finally {
    busy.value = false
    confirmation.value?.close()
    await open()
    status.value = result
  }
}
const status = ref('')
defineExpose({ open })
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" aria-label="图片管理" @close="clear(); status = ''" @keydown.stop>
      <header><strong>图片管理 · {{ items.length }}</strong><button @click="dialog?.close()">关闭</button></header>
      <p v-if="status || message" role="status">{{ message || status }}</p>
      <p v-if="warning" role="alert">{{ warning }}</p>
      <div v-if="items.length" class="filters">
        <button v-for="f in filters" :key="f" :aria-pressed="filter === f" @click="switchFilter(f)">{{ f }}</button>
        <span>{{ filtered.length }} 张</span>
        <template v-if="filter === '无引用' && !warning && filtered.length">
          <button @click="checked = filtered.map(item => item.url)">全选</button>
          <button :disabled="!checked.length" @click="checked = []">取消全选</button>
        </template>
      </div>
      <p v-if="items.length && !filtered.length">没有符合条件的图片。</p>
      <main v-if="selected">
        <div class="grid" :key="page">
          <div v-for="item in visible" :key="item.url" class="tile">
            <button :aria-pressed="selected.url === item.url" @click="selected = item">
              <img :src="item.url" loading="lazy" :alt="item.url.split('/').pop()" />
            </button>
            <input v-if="filter === '无引用' && !warning" v-model="checked" type="checkbox" :value="item.url" aria-label="选择清理" />
          </div>
        </div>
        <aside>
          <img :src="selected.url" alt="预览" />
          <small>{{ selected.url.split('.').pop()?.toUpperCase() }} · {{ bytes(selected.size) }} · {{ new Date(selected.modifiedAt).toLocaleDateString() }}</small>
          <small v-if="selected.originalSize">另存原图 {{ bytes(selected.originalSize) }}</small>
          <a :href="originalImage(selected.url)" target="_blank" rel="noopener">查看原图</a>
          <strong>引用位置 · {{ selected.references.length }}</strong>
          <button v-for="(ref, i) in selected.references" :key="i" :disabled="ref.trash || ref.kind === '本机草稿'"
            @click="jump(ref.path)">{{ ref.trash ? '回收站 · ' : '' }}{{ ref.kind }} · {{ ref.path }}</button>
          <small>{{ warning ? '仅显示服务端已确认的引用。' : '已检查正文、属性、回收站和本浏览器草稿。' }}</small>
        </aside>
      </main>
      <footer v-if="selected">
        <template v-if="filtered.length > count">
          <button :disabled="!page" @click="showPage(page - 1)">上一页</button>
          {{ page + 1 }} / {{ Math.ceil(filtered.length / count) }}
          <button :disabled="(page + 1) * count >= filtered.length" @click="showPage(page + 1)">下一页</button>
        </template>
        <button v-if="chosen.length" class="danger" @click="phrase = ''; confirmation?.showModal()">清理 {{ chosen.length }} 张 · {{ bytes(total) }}</button>
        <button v-else-if="canInsert" class="insert" @click="insert">插入正文</button>
      </footer>
    </dialog>
    <dialog ref="confirmation" class="confirmation" aria-label="确认清理图片" @keydown.stop @cancel="busy && $event.preventDefault()">
      <form @submit.prevent="cleanup">
        <strong>永久删除 {{ chosen.length }} 张图片及其保留的原图</strong>
        <p>预计释放 {{ bytes(total) }}。图片不进入回收站，无法撤销。请先确认其他设备或浏览器没有尚未同步的草稿引用这些图片。</p>
        <div class="preview"><img v-for="item in chosen" :key="item.url" loading="lazy" :src="item.url" alt="待删除图片" /></div>
        <p><label>输入「永久删除」确认<input v-model="phrase" :disabled="busy" autocomplete="off" /></label></p>
        <footer>
          <button type="button" :disabled="busy" @click="confirmation?.close()">取消</button>
          <button class="danger" :disabled="busy || phrase !== '永久删除'">{{ busy ? '检查中…' : '永久删除' }}</button>
        </footer>
      </form>
    </dialog>
  </Teleport>
</template>

<style scoped>
dialog { margin: auto; width: min(880px, 94vw); padding: 18px; border: 1px solid var(--line); border-radius: 12px; background: var(--bg); color: var(--ink); }
dialog::backdrop { background: #1116; }
header, footer { display: flex; align-items: center; gap: 8px; font-size: 14px; }
header { justify-content: space-between; }
main { display: grid; grid-template-columns: 2fr 1fr; gap: 18px; margin: 14px 0; }
.grid, aside { overflow: auto; max-height: 62vh; display: grid; align-content: start; gap: 8px; min-width: 0; }
.grid { grid-template-columns: repeat(auto-fill, minmax(92px, 1fr)); }
button { background: var(--surface); color: inherit; border: 1px solid var(--line); border-radius: 6px; padding: 6px 10px; cursor: pointer; }
button:disabled { opacity: .45; }
.tile > button { width: 100%; aspect-ratio: 1; padding: 3px; min-width: 0; }
.grid img { width: 100%; height: 100%; object-fit: cover; display: block; }
aside { overflow-wrap: anywhere; font-size: 14px; }
aside img { width: 100%; height: 24vh; object-fit: contain; }
aside small { color: var(--muted); }
aside a { color: var(--accent); }
.insert { margin-left: auto; }
.insert, button[aria-pressed=true] { border-color: var(--accent); background: var(--accent-soft); color: var(--accent); }
@media (max-width: 620px) { main { grid-template-columns: 1fr; } .grid, aside { max-height: 30vh; } }
.tile { position: relative; min-width: 0; }
.tile input { position: absolute; left: 7px; top: 7px; width: 18px; height: 18px; accent-color: var(--accent); }
.filters, footer { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-top: 10px; font-size: 13px; }
aside button { text-align: left; overflow-wrap: anywhere; }
aside button:disabled { cursor: default; opacity: .8; }
.danger { color: #c34d44; margin-left: auto; }
.confirmation { width: min(430px, 94vw); }
.confirmation input { padding: 8px; color: inherit; background: var(--surface); border: 1px solid var(--line); width: 100%; }
.preview { display: flex; overflow-x: auto; gap: 6px; }
.preview img { width: 64px; height: 64px; object-fit: cover; }
[role=alert] { color: #c34d44; font-size: 14px; }
</style>
