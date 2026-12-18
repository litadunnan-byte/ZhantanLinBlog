<script setup lang="ts">
import { computed, ref } from 'vue'
import { categoryPath, includesCategory } from '../lib/catalog'

type Note = { source: string, category: string, tags: string[], visibility: string, modifiedAt: number }
type Action = 'rename' | 'merge' | 'remove'
const props = defineProps<{ notes: Note[], dirty: string[] }>()
const emit = defineEmits<{ saved: [kind: 'category' | 'tag', from: string, to: string], batchSaved: [] }>()
const batch = ref<Set<string>>()
const additions = ref('')
const removals = ref(new Set<string>())
const dialog = ref<HTMLDialogElement>()
const kind = ref<'category' | 'tag'>('category')
const from = ref('')
const action = ref<Action>('rename')
const input = ref('')
const busy = ref(false)
const error = ref('')
const category = computed(() => kind.value === 'category')
const label = computed(() => category.value ? '分类' : '标签')
const actions = { rename: '重命名', merge: '合并', remove: '删除' } as const
const parent = computed(() => from.value.slice(0, from.value.lastIndexOf('/') + 1))
const affected = computed(() => props.notes.filter(n => batch.value ? batch.value.has(n.source) : category.value
  ? includesCategory(categoryPath(n.category), from.value) : n.tags.includes(from.value)))
const editable = computed(() => affected.value.filter(n => n.visibility === 'PRIVATE'))
const presentTags = computed(() => [...new Set(editable.value.flatMap(n => n.tags))])
const addedTags = computed(() => additions.value.split(/[,，、]/).map(t => t.trim()).filter(Boolean))
const changes = computed(() => editable.value.flatMap(note => {
  if (!batch.value) return [change(note)]
  const path = input.value.trim() ? categoryPath(input.value) : note.category
  const tags = [...new Set([...note.tags.filter(t => !removals.value.has(t)), ...addedTags.value])]
  if (path === note.category && tags.length === note.tags.length && tags.every((t, i) => t === note.tags[i])) return []
  return [{ source: note.source, modifiedAt: note.modifiedAt, category: path, tags }]
}))
const choices = computed(() => {
  const names = new Set<string>()
  for (const note of props.notes) {
    if (!category.value) {
      for (const tag of note.tags) names.add(tag)
    } else {
      const parts = categoryPath(note.category).split('/')
      for (let i = 1; i <= parts.length; i++) names.add(parts.slice(0, i).join('/'))
    }
  }
  return [...names].filter(name => category.value
    ? name !== '未分类' && !includesCategory(name, from.value) : name !== from.value).sort()
})
const target = computed(() => action.value === 'remove' ? ''
  : (action.value === 'rename' && category.value ? parent.value : '') + input.value.trim())
const warning = computed(() => {
  if (!editable.value.length) return '没有可修改的私人笔记。'
  if (changes.value.some(n => props.dirty.includes(n.source))) return '请先保存涉及的笔记。'
  if (batch.value) {
    if (addedTags.value.some(t => removals.value.has(t))) return '同一标签不能同时添加和移除。'
    if (input.value.trim() && !input.value.split('/').some(part => part.trim())) return '请填写有效的分类名称。'
    return ''
  }
  if (action.value === 'merge' && !choices.value.length) return '没有其他可合并的' + label.value + '。'
  if (action.value !== 'rename') return ''
  if (category.value && (input.value.includes('/') || target.value === '未分类')) return '请输入单层分类名称，不能使用保留名称“未分类”。'
  return choices.value.includes(target.value) ? '该名称已存在，请使用合并。' : ''
})

function choose(next: Action) {
  action.value = next
  error.value = ''
  input.value = next === 'rename' ? from.value.slice(category.value ? parent.value.length : 0) : ''
}
function open(event: MouseEvent, type: 'category' | 'tag', name: string) {
  if (matchMedia('(pointer: coarse), (hover: none)').matches || (type === 'category' && name === '未分类')) return
  event.preventDefault()
  batch.value = undefined
  kind.value = type
  from.value = name
  choose('rename')
  dialog.value?.showModal()
}
function openBatch(paths: Set<string>) {
  batch.value = new Set(paths)
  input.value = additions.value = error.value = ''
  removals.value.clear()
  dialog.value?.showModal()
}
defineExpose({ open, openBatch })

function change(note: Note) {
  let { source, modifiedAt, category: path, tags } = note
  if (category.value) {
    const suffix = categoryPath(path).slice(from.value.length)
    path = target.value ? target.value + suffix : '未分类'
  } else {
    tags = [...new Set(tags.map(t => t === from.value ? target.value : t).filter(Boolean))]
  }
  return { source, modifiedAt, category: path, tags }
}
async function save() {
  if (busy.value || warning.value || !changes.value.length) return
  if (!batch.value && (target.value === from.value || (action.value !== 'remove' && !input.value.trim()))) return
  busy.value = true
  try {
    const response = await fetch('/api/library/facets/batch', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify(changes.value),
    })
    if (response.status !== 204) {
      error.value = response.status === 409 ? '文件已变化，请关闭窗口并刷新后重试。'
        : response.status === 422 ? '存在无法安全修改的 YAML 标头，请检查后重试。' : '保存失败，请刷新后检查文件。'
      return
    }
    if (batch.value) emit('batchSaved')
    else emit('saved', kind.value, from.value, target.value)
    dialog.value?.close()
  } catch {
    error.value = '无法确认保存结果，请刷新检查。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="manage-title" @cancel="busy && $event.preventDefault()">
    <form @submit.prevent="save">
      <strong id="manage-title">{{ batch ? '批量调整分类与标签' : '管理' + label + ' · ' + from }}</strong>
      <template v-if="batch">
        <label>统一分类
          <input v-model="input" list="category-options" :disabled="busy" placeholder="留空保持原分类，输入“未分类”可清除" />
        </label>
        <label>添加标签
          <input v-model="additions" list="tag-options" :disabled="busy" placeholder="多个标签用逗号分隔" />
        </label>
        <div v-if="presentTags.length" class="remove-tags">
          <small>勾选要移除的标签</small>
          <label v-for="name in presentTags" :key="name">
            <input v-model="removals" type="checkbox" :value="name" :disabled="busy" />{{ name }}
          </label>
        </div>
        <small v-if="batch.size > affected.length">已跳过 {{ batch.size - affected.length }} 个文件夹</small>
      </template>
      <template v-else>
      <div class="actions">
        <button v-for="(text, key) in actions" :key="key" type="button" :disabled="busy"
          :aria-pressed="action === key" @click="choose(key)">{{ text }}</button>
      </div>
      <label v-if="action === 'rename'">新名称
        <input v-model="input" :disabled="busy" required />
      </label>
      <label v-else-if="action === 'merge'">合并到
        <select v-model="input" :disabled="busy" required>
          <option disabled value="">选择已有{{ label }}</option>
          <option v-for="name in choices" :key="name">{{ name }}</option>
        </select>
      </label>
      <p v-else>{{ category ? '将删除此分类及全部子分类，下列笔记统一转入「未分类」。' : '从下列笔记移除此标签。' }}不会删除文件。</p>
      </template>
      <small>涉及 {{ editable.length }} 篇私人笔记<span v-if="affected.length > editable.length">，跳过 {{ affected.length - editable.length }} 篇公开文章</span></small>
      <ul v-if="editable.length">
        <li v-for="note in editable" :key="note.source">{{ note.source }}</li>
      </ul>
      <p v-if="warning || error" role="alert">{{ warning || error }}</p>
      <footer>
        <button type="button" :disabled="busy" @click="dialog?.close()">取消</button>
        <button v-if="batch" :disabled="busy || !!warning || !changes.length">{{ busy ? '正在保存…' : '保存变更（' + changes.length + '）' }}</button>
        <button v-else :class="{ danger: action === 'remove' }" :disabled="busy || !!warning || target === from || (action !== 'remove' && !input.trim())">
          {{ busy ? '正在保存…' : '确认' + actions[action] }}
        </button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
dialog { margin: auto; width: min(440px, 92vw); padding: 22px; border: 1px solid var(--line); border-radius: 12px; background: var(--bg); color: var(--ink); }
dialog::backdrop { background: #1116; }
form, label { display: grid; gap: 12px; overflow-wrap: anywhere; }
.actions, footer { display: flex; gap: 6px; justify-content: flex-end; }
.actions button { flex: 1; }
.remove-tags { display: flex; flex-wrap: wrap; gap: 8px; max-height: 16vh; overflow: auto; }
.remove-tags small { width: 100%; }
.remove-tags label { display: flex; align-items: center; gap: 4px; cursor: pointer; }
.remove-tags input { accent-color: var(--accent); }
button, input, select { font: inherit; color: inherit; border: none; border-radius: 6px; padding: 8px 12px; background: var(--surface); min-width: 0; }
button { cursor: pointer; }
button:hover { background: var(--line); }
button:disabled { opacity: .5; cursor: default; }
[aria-pressed=true], footer button:last-child { background: var(--accent-soft); color: var(--accent); }
footer button.danger, [role=alert] { color: light-dark(#ae332c, #ff938b); }
ul, p { margin: 0; }
ul { padding-left: 18px; max-height: 24vh; overflow: auto; }
small, ul { color: var(--muted); font-size: 13px; }
</style>
