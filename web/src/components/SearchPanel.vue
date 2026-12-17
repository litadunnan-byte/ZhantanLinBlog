<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { Search, X } from 'lucide-vue-next'
import { articleUrl, categoryPath } from '../lib/catalog'
import { buildIndex, filtersFrom, search, searchUrl } from '../lib/search'
import type { PublicPost } from '../types'

const props = defineProps<{ posts: PublicPost[], params?: URLSearchParams, quick?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const filters = ref(filtersFrom(props.params || new URLSearchParams()))
const historyKey = 'minovale-public-queries'
const recent = ref<string[]>([])
const active = ref(-1)
const input = ref<HTMLInputElement>()
const index = shallowRef<ReturnType<typeof buildIndex>>([])
const status = ref<'loading' | 'ready' | 'error'>('loading')
let controller: AbortController | undefined
const url = computed(() => searchUrl(filters.value))
const results = computed(() => search(index.value, filters.value))
const shown = computed(() => props.quick ? results.value.slice(0, 5) : results.value)
const categories = computed(() => [...new Set(index.value.flatMap(({post}) => {
  const path = categoryPath(post.category).split('/')
  return path.map((_, i) => path.slice(0, i + 1).join('/'))
}))])
const tags = computed(() => [...new Set(index.value.flatMap(({post}) => post.tags))])
const invalid = computed(() => filters.value.end && filters.value.start > filters.value.end)

async function load() {
  controller?.abort()
  const request = controller = new AbortController()
  status.value = 'loading'
  try {
    const response = await fetch('/api/posts/search/index', { signal: request.signal, cache: 'no-store' })
    if (!response.ok) throw new Error()
    const entries: {slug: string, text: string}[] = await response.json()
    index.value = buildIndex(props.posts, new Map(entries.map(item => [item.slug, item.text])))
    status.value = 'ready'
  } catch {
    if (!request.signal.aborted) status.value = 'error'
  }
}

function reset() {
  filters.value = filtersFrom(new URLSearchParams())
}
function remember(clear = false) {
  const term = filters.value.q.trim()
  if (clear) recent.value = []
  else if (term) recent.value = [term, ...recent.value.filter(item => item !== term)].slice(0, 8)
  try { localStorage.setItem(historyKey, JSON.stringify(recent.value)) } catch { /* 本次有效 */ }
}
function leave() {
  remember()
  emit('close')
}
function submit() {
  if (invalid.value) return
  const hit = shown.value[active.value]
  location.hash = hit ? articleUrl(hit.post.slug, '', url.value) : url.value
  leave()
}
function move(step: number) {
  if (!shown.value.length || invalid.value) return
  if (active.value < 0 && step < 0) active.value = shown.value.length - 1
  else active.value = (active.value + step + shown.value.length) % shown.value.length
  document.getElementById(resultId(active.value))?.scrollIntoView({ block: 'nearest' })
}
function resultId(i: number) { return (props.quick ? 'quick-' : 'result-') + i }
watch(url, value => {
  active.value = -1
  if (!props.quick) window.history.replaceState(null, '', value)
})
watch(() => props.params, p => { if (p) filters.value = filtersFrom(p) })
onMounted(() => {
  try {
    const saved = JSON.parse(localStorage.getItem(historyKey) || '[]')
    if (Array.isArray(saved)) recent.value = saved.filter(item => typeof item === 'string')
  } catch { /* 无可用历史 */ }
  if (props.quick) input.value?.focus({ preventScroll: true })
  load()
})
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="discover" :class="{ quick }">
    <div class="lineup">
      <h1>{{ quick ? '搜索公开文章' : '文章搜索' }}</h1>
      <button v-if="quick" aria-label="关闭搜索" @click="emit('close')"><X :size="19" /></button>
    </div>
    <form @submit.prevent="submit">
      <Search :size="19" />
      <input ref="input" type="search" v-model="filters.q" aria-label="搜索关键词"
        placeholder="搜索标题、正文、分类或标签" maxlength="120"
        @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" />
      <button type="submit">搜索</button>
    </form>
    <div v-if="!filters.q && recent.length" class="history">
      最近搜索
      <button v-for="term in recent" :key="term" @click="filters.q = term">{{ term }}</button>
      <button @click="remember(true)">清空</button>
    </div>
    <div v-if="!quick" class="filters">
      <label>分类<select v-model="filters.category"><option value="">全部分类</option>
        <option v-for="c in categories" :key="c">{{ c }}</option></select></label>
      <label>标签<select v-model="filters.tag"><option value="">全部标签</option>
        <option v-for="t in tags" :key="t">{{ t }}</option></select></label>
      <label>开始日期<input type="date" v-model="filters.start" /></label>
      <label>结束日期<input type="date" v-model="filters.end" /></label>
      <label>排序<select v-model="filters.order"><option value="score">相关度</option><option value="date">最新发布</option></select></label>
      <button @click="reset">重置</button>
    </div>
    <p v-if="status === 'loading'">正在读取公开文章…</p>
    <p v-else-if="status === 'error'">搜索暂不可用 <button @click="load">重试</button></p>
    <p v-else-if="invalid" role="alert">结束日期不能早于开始日期</p>
    <template v-else>
      <p aria-live="polite">{{ results.length ? '共 ' + results.length + ' 篇' : '没有匹配的文章，请更换关键词或筛选条件。' }}</p>
      <a v-for="(item, i) in shown" :id="resultId(i)" :key="item.post.slug" class="result"
        :class="{ current: active === i }" :href="articleUrl(item.post.slug, '', url)" @click="leave">
        <strong><component v-for="(part,j) in item.title" :key="j" :is="part.hit ? 'mark' : 'span'">{{ part.value }}</component></strong>
        <p><component v-for="(part,j) in item.snippet" :key="j" :is="part.hit ? 'mark' : 'span'">{{ part.value }}</component></p>
        <small>{{ item.post.date }}　<component v-for="(part,j) in item.meta" :key="j" :is="part.hit ? 'mark' : 'span'">{{ part.value }}</component></small>
      </a>
      <a v-if="quick" class="more" :href="url" @click="leave">查看全部结果与筛选 →</a>
    </template>
  </section>
</template>
