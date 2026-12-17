<script setup lang="ts">
import { computed, ref } from 'vue'
import { FileText, Folder, X } from 'lucide-vue-next'

type Item = { id: string, path: string, deletedAt: string }
const props = defineProps<{ reload: () => Promise<void> }>()
const dialog = ref<HTMLDialogElement>()
const items = ref<Item[]>([])
const picked = ref<string[]>([])
const busy = ref(false)
const error = ref('')
const notice = ref('')
const dates = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })

async function open() {
  if (busy.value) return
  dialog.value?.showModal()
  picked.value = []
  items.value = []
  error.value = notice.value = ''
  busy.value = true
  try {
    const response = await fetch('/api/library/trash', { cache: 'no-store' })
    if (!response.ok) throw new Error()
    items.value = await response.json()
  } catch {
    error.value = '回收站加载失败，请关闭后重试。'
  } finally {
    busy.value = false
  }
}
defineExpose({ open })

const selected = computed(() => items.value.filter(item => picked.value.includes(item.id)))
const confirmDialog = ref<HTMLDialogElement>()
const pending = ref<Item[]>([])
const clearing = ref(false)
const phrase = computed(() => clearing.value ? '清空回收站' : '永久删除')
const typed = ref('')
const confirmed = computed(() => typed.value === phrase.value)

function askPurge(batch: Item[], all = false) {
  if (busy.value || !batch.length) return
  pending.value = [...batch]
  typed.value = ''
  clearing.value = all
  confirmDialog.value?.showModal()
}

async function purge() {
  if (busy.value || !confirmed.value || !pending.value.length) return
  busy.value = true
  notice.value = error.value = ''
  let completed = 0
  try {
    for (const item of pending.value) {
      const response = await fetch('/api/library/trash/purge', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify({ id: item.id }),
      })
      if (response.status !== 204) {
        error.value = '在「' + item.path + '」处停止，请重新打开回收站检查内容。'
        break
      }
      items.value = items.value.filter(row => row.id !== item.id)
      picked.value = picked.value.filter(id => id !== item.id)
      completed++
    }
  } catch {
    error.value = '连接中断，请重新打开回收站检查结果。'
  } finally {
    if (completed) notice.value = '已永久删除 ' + completed + ' 项。'
    busy.value = false
    confirmDialog.value?.close()
    pending.value = []
  }
}

async function restore(batch: Item[]) {
  if (busy.value || !batch.length) return
  busy.value = true
  notice.value = error.value = ''
  const restored: string[] = []
  // 先恢复父目录，减少重复创建目录。
  batch.sort((a, b) => a.path.length - b.path.length)
  try {
    for (const item of batch) {
      const result = await fetch('/api/library/trash/restore', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify({ id: item.id }),
      })
      if (!result.ok) {
        const reason = result.status === 403 ? '内容已变化或没有权限'
          : result.status === 409 ? '原目录不可用或回收站内容已变化' : '请重新打开回收站检查'
        error.value = '恢复「' + item.path + '」时停止，' + reason + '。'
        break
      }
      const path = await result.text()
      restored.push(path)
      items.value = items.value.filter(row => row.id !== item.id)
      picked.value = picked.value.filter(id => id !== item.id)
    }
  } catch {
    error.value = '连接中断，请重新打开回收站检查结果。'
  } finally {
    if (restored.length) {
      notice.value = '已恢复 ' + restored.length + ' 项：' + restored.join('、')
      await props.reload()
    }
    busy.value = false
  }
}
</script>

<template>
  <dialog ref="dialog" class="bin" aria-labelledby="bin-title" @cancel="busy && $event.preventDefault()">
    <header>
      <h2 id="bin-title">回收站</h2>
      <button aria-label="关闭回收站" :disabled="busy" @click="dialog?.close()"><X /></button>
    </header>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="items.length">
      <div class="tools">
        <label><input type="checkbox" :disabled="busy" :checked="picked.length === items.length"
          :indeterminate="!!picked.length && picked.length < items.length"
          @change="picked = picked.length === items.length ? [] : items.map(i => i.id)" />全选</label>
        <button :disabled="busy || !picked.length" @click="restore([...selected])">
          恢复所选（{{ picked.length }}）
        </button>
        <button class="danger" :disabled="busy || !picked.length" @click="askPurge(selected)">永久删除所选</button>
      </div>
      <ul>
        <li v-for="item in items" :key="item.id">
          <label>
            <input v-model="picked" type="checkbox" :value="item.id" :disabled="busy" />
            <component :is="item.path.endsWith('/') ? Folder : FileText" />
            <span><b>{{ item.path.replace(/\/$/, '').split('/').pop() }}</b><small>{{ item.path }}</small></span>
          </label>
          <time :datetime="item.deletedAt">{{ dates.format(new Date(item.deletedAt)) }}</time>
          <button :disabled="busy" @click="restore([item])">恢复</button>
          <button class="danger" :disabled="busy" @click="askPurge([item])">永久删除</button>
        </li>
      </ul>
      <footer>
        <small>恢复时自动补建目录，同名文件夹合并，同名文件添加序号。</small>
        <button class="danger" :disabled="busy" @click="askPurge(items, true)">清空回收站</button>
      </footer>
    </template>
    <p v-else-if="!error" class="empty">{{ busy ? '正在加载…' : '回收站为空' }}</p>
    <dialog ref="confirmDialog" class="confirm" aria-labelledby="purge-title" @cancel="busy && $event.preventDefault()">
      <h2 id="purge-title">{{ phrase }}？</h2>
      <p>以下 {{ pending.length }} 项及其全部内容将被永久删除，无法恢复。</p>
      <ul>
        <li v-for="item in pending" :key="item.id">
          <span>{{ item.path }}</span><time>{{ dates.format(new Date(item.deletedAt)) }}</time>
        </li>
      </ul>
      <label for="purge-input">请输入「{{ phrase }}」以确认</label>
      <input id="purge-input" v-model="typed" autofocus autocomplete="off" :disabled="busy" />
      <footer>
        <button :disabled="busy" @click="confirmDialog?.close()">取消</button>
        <button class="danger" :disabled="busy || !confirmed" @click="purge">{{ busy ? '正在删除…' : '确认' + phrase }}</button>
      </footer>
    </dialog>
  </dialog>
</template>

<style scoped>
dialog.bin, dialog.confirm {
  width: min(680px, 94vw); margin: auto; padding: 20px; border: 1px solid var(--line);
  border-radius: 12px; background: var(--bg); color: var(--ink); overflow-wrap: anywhere;
}
dialog.confirm { width: min(460px, 90vw); }
footer, .confirm li { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
#purge-input {
  box-sizing: border-box; width: 100%; margin: 8px 0 16px; padding: 9px 10px;
  background: var(--surface); color: var(--ink); border: 1px solid var(--line-strong); border-radius: 6px;
}
#purge-input:focus { outline: 2px solid var(--accent); outline-offset: 1px; }
.confirm footer { justify-content: flex-end; }
.confirm span { min-width: 0; }
.tools { flex-wrap: wrap; }
button { white-space: nowrap; }
button.danger { background: transparent; color: light-dark(#ae332c, #ff938b); }
.confirm button.danger { background: #ae332c; color: white; }
.confirm button.danger:hover:enabled { background: #94251f; }
.bin::backdrop, .confirm::backdrop { background: #1116; }
header, .tools, li, label, button { display: flex; align-items: center; gap: 10px; }
header, .tools { justify-content: space-between; }
h2 { margin: 0; font-size: 18px; }
ul { list-style: none; padding: 0; margin: 6px 0 14px; max-height: 48vh; overflow: auto; }
li { border-top: 1px solid var(--line); padding: 10px 0; }
label { flex: 1; min-width: 0; cursor: pointer; }
input { accent-color: var(--accent); }
svg { width: 17px; height: 17px; flex: none; }
button { border: 0; background: var(--accent-soft); color: var(--accent); border-radius: 6px; padding: 7px 10px; cursor: pointer; }
button:disabled { opacity: .5; cursor: default; }
header button { background: transparent; color: var(--muted); }
button:hover:enabled { background: var(--line); }
small, time, .empty { display: block; color: var(--muted); font-size: 12px; }
time { white-space: nowrap; }
.empty { text-align: center; padding: 28px; }
[role=status] { color: var(--accent); max-height: 12vh; overflow: auto; }
[role=alert] { color: light-dark(#ae332c, #ff938b); }
</style>
