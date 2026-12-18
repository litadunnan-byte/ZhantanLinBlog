<script setup lang="ts">
import { ref, watch } from 'vue'

const props = defineProps<{
  note?: { source: string, visibility: string, category: string, tags?: string[], modifiedAt: number }
  title: string
  editable: boolean
}>()
defineEmits<{ edit: [] }>()
const raw = defineModel<boolean>('raw', { required: true })
const yaml = ref('')
const date = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
function formatModified(value: number) {
  const modified = new Date(value)
  return Number.isFinite(modified.getTime()) ? date.format(modified) : '未知'
}
watch([raw, () => props.note?.source, () => props.note?.modifiedAt], async ([show, source], _, cleanup) => {
  if (!show || !source) return
  const request = new AbortController()
  cleanup(() => request.abort())
  yaml.value = '正在读取…'
  try {
    const response = await fetch('/api/library/properties', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ source }), signal: request.signal,
    })
    if (!response.ok) throw new Error()
    const data = await response.json()
    if (!request.signal.aborted) yaml.value = data.yaml || '没有 YAML 标头'
  } catch {
    if (!request.signal.aborted) yaml.value = '读取失败，请重新打开 YAML 视图'
  }
}, { immediate: true })
</script>

<template>
  <div class="properties">
    <div class="modes">
      <button :aria-pressed="!raw" @click="raw = false">可视化</button>
      <button :aria-pressed="raw" @click="raw = true">YAML</button>
    </div>
    <template v-if="raw">
      <p>{{ note ? '已保存的文件标头 · 只读' : '首次保存后可查看文件标头' }}</p>
      <pre v-if="note">{{ yaml }}</pre>
    </template>
    <template v-else>
      <dl>
        <dt>标题</dt><dd>{{ title || '未命名' }}</dd>
        <dt>相对路径</dt><dd>{{ note?.source ?? '尚未保存' }}</dd>
        <dt>可见性</dt><dd>{{ note?.visibility === 'PUBLIC' ? '公开' : '私人' }}</dd>
        <dt>分类</dt><dd>{{ note?.category || '未分类' }}</dd>
        <dt>标签</dt><dd>{{ note?.tags?.join('、') || '无' }}</dd>
        <template v-if="note"><dt>修改时间</dt><dd>{{ formatModified(note.modifiedAt) }}</dd></template>
      </dl>
      <button v-if="editable" @click="$emit('edit')">编辑分类与标签</button>
    </template>
  </div>
</template>

<style scoped>
.properties { padding: 14px; overflow: auto; overflow-wrap: anywhere; }
.modes { display: flex; gap: 4px; }
button { border: 0; border-radius: 5px; background: transparent; color: var(--accent); cursor: pointer; padding: 6px 9px; font-size: 13px; }
button:hover, button[aria-pressed=true] { background: var(--accent-soft); }
button[aria-pressed=false], dt, p { color: var(--muted); }
dt, p { margin-top: 16px; font-size: 12px; }
dd { margin: 4px 0 0; line-height: 1.6; }
pre { white-space: pre-wrap; font: 13px/1.7 var(--mono); }
</style>
