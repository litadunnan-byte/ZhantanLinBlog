<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import MarkdownIt from 'markdown-it'
import { originalImage } from '../lib/imageUpload'

type Item = { url: string, size: number, modifiedAt: number }
const props = defineProps<{ owner: number, canInsert: boolean }>()
const emit = defineEmits<{ insert: [url: string] }>()
const dialog = ref<HTMLDialogElement>()
const items = shallowRef<Item[]>([])
const selected = ref<Item>()
const message = ref('')
const page = ref(0)
const count = 24
const documents = shallowRef(new Map<string, string>())
const covers = shallowRef(new Map<string, string | undefined>())
const renderer = new MarkdownIt({ html: false })
const references = computed(() => {
  const url = selected.value?.url
  if (!url) return []
  const original = originalImage(url)
  const key = url.split('/').pop()!.slice(0, 36)
  const paths: string[] = []
  for (const [path, body] of documents.value) {
    const cover = covers.value.get(path)
    if (cover === url || cover === original.slice(location.origin.length)) {
      paths.push(path + '（封面）')
      continue
    }
    if (!body.includes(key)) continue
    const matches = renderer.parse(body, {}).some(block => block.children?.some(token => {
      if (token.type !== 'image') return false
      const src = token.attrGet('src')
      return src === url || src === location.origin + url || src === original ||
        src === original.slice(location.origin.length)
    }))
    if (matches) paths.push(path.startsWith('draft:') ? '未保存笔记 ' + path.slice(6) : path)
  }
  return paths
})
let request: AbortController | undefined
function clear() {
  request?.abort()
  items.value = []
  selected.value = undefined
  documents.value = new Map()
  covers.value = new Map()
}
function showPage(index: number) {
  page.value = index
  selected.value = items.value[index * count]
}
async function open(notes: Map<string, string>, images: Map<string, string | undefined>) {
  clear()
  covers.value = images
  documents.value = notes
  const controller = request = new AbortController()
  dialog.value?.showModal()
  message.value = '正在读取图库…'
  try {
    const response = await fetch('/api/library/images?accountId=' + props.owner, { signal: controller.signal })
    if (!response.ok) throw new Error()
    const list: Item[] = await response.json()
    if (controller.signal.aborted) return
    items.value = list
    showPage(0)
    message.value = list.length ? '' : '暂无图片，上传本地图片后可在这里查看。'
  } catch {
    if (!controller.signal.aborted) message.value = '无法读取图库，请检查登录状态和后端服务。'
  }
}
function insert() {
  if (!selected.value || !props.canInsert) return
  dialog.value?.close()
  emit('insert', selected.value.url)
}
defineExpose({ open })
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" aria-label="图片管理" @close="clear" @keydown.stop>
      <header><strong>图片管理 · {{ items.length }}</strong><button @click="dialog?.close()">关闭</button></header>
      <p v-if="message" role="status">{{ message }}</p>
      <main v-else-if="selected">
        <div class="grid" :key="page">
          <button v-for="item in items.slice(page * count, (page + 1) * count)" :key="item.url"
            :aria-pressed="selected.url === item.url" @click="selected = item">
            <img :src="item.url" loading="lazy" :alt="item.url.split('/').pop()" />
          </button>
        </div>
        <aside>
          <img :src="selected.url" alt="预览" />
          <small>{{ selected.url.split('.').pop()?.toUpperCase() }} · {{ Math.ceil(selected.size / 1024) }} KB · {{ new Date(selected.modifiedAt).toLocaleDateString() }}</small>
          <a :href="originalImage(selected.url)" target="_blank" rel="noopener">查看原图</a>
          <strong>当前笔记引用 · {{ references.length }}</strong>
          <small v-for="path in references" :key="path">{{ path }}</small>
          <small>统计当前知识库正文、封面和已打开的草稿。</small>
        </aside>
      </main>
      <footer v-if="selected">
        <template v-if="items.length > count">
          <button :disabled="!page" @click="showPage(page - 1)">上一页</button>
          {{ page + 1 }} / {{ Math.ceil(items.length / count) }}
          <button :disabled="(page + 1) * count >= items.length" @click="showPage(page + 1)">下一页</button>
        </template>
        <button v-if="canInsert" class="insert" @click="insert">插入正文</button>
      </footer>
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
.grid button { aspect-ratio: 1; padding: 3px; min-width: 0; }
.grid img { width: 100%; height: 100%; object-fit: cover; display: block; }
aside { overflow-wrap: anywhere; font-size: 14px; }
aside img { width: 100%; height: 24vh; object-fit: contain; }
aside small { color: var(--muted); }
aside a { color: var(--accent); }
.insert { margin-left: auto; }
.insert, button[aria-pressed=true] { border-color: var(--accent); background: var(--accent-soft); color: var(--accent); }
@media (max-width: 620px) { main { grid-template-columns: 1fr; } .grid, aside { max-height: 30vh; } }
</style>
