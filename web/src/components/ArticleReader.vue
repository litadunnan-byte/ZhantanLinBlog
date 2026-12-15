<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowUp, ChevronRight, Link2, List, PanelLeft, PanelRight, Settings2, X } from 'lucide-vue-next'
import { isListUrl, articleUrl, buildTree, categoryPath, postsUrl } from '../lib/catalog'
import { mode, modes, selectMode } from '../lib/theme'
import { drawDiagrams, renderMarkdown } from '../lib/markdown'
import { authorUrl } from '../lib/profile'
import type { PublicPost } from '../types'
import CategoryTree from './CategoryTree.vue'
import ImageViewer from './ImageViewer.vue'
import '../reader.css'

const props = defineProps<{ slug: string, posts: PublicPost[], params: URLSearchParams }>()
const index = computed(() => props.posts.findIndex(p => p.slug === props.slug))
const tree = computed(() => buildTree(props.posts))
const back = computed(() => {
  const from = props.params.get('from')
  return from && isListUrl(from) ? from : postsUrl()
})
const backLabel = computed(() => {
  if (back.value.startsWith('#/search')) return '搜索结果'
  if (back.value.startsWith('#/archive')) return '文章归档'
  if (back.value.startsWith('#/about')) return '作者主页'
  return '文章列表'
})
const detail = ref<{ post: PublicPost, updated: string, body: string }>()
const post = computed(() => detail.value?.post)
const error = ref('')
const content = ref<HTMLElement>()
const viewer = ref<InstanceType<typeof ImageViewer>>()
const coverFailed = ref(false)
const settings = ref(false)
const left = ref(true)
const right = ref(true)
const mobile = ref(false)
const bar = ref(true)
const width = ref(210)
const message = ref('')
const defaults = { serif: false, font: 17, spacing: 1.85, width: 760, numbers: true, wrap: false }
const prefs = ref({ ...defaults })
const progressKey = 'reading:' + props.slug
const resume = ref(0)
const active = ref('')
const collapsed = ref(new Set<string>())
const headings = ref<{ id: string, label: string, level: number, parents: string[], branch: boolean }[]>([])
const visible = computed(() => headings.value.filter(h => !h.parents.some(id => collapsed.value.has(id))))
const controller = new AbortController()
const originalTitle = document.title
let timer = 0
let lastY = 0
let ready = false

try {
  Object.assign(prefs.value, JSON.parse(localStorage.getItem('reader') || '{}'))
  resume.value = Number(localStorage.getItem(progressKey)) || 0
} catch { /* 存储不可用时沿用默认值 */ }
watch(prefs, value => {
  try { localStorage.setItem('reader', JSON.stringify(value)) } catch { /* 仅当前页面 */ }
}, { deep: true })

function outline(host: HTMLElement) {
  const stack: { level: number, id: string }[] = []
  const nodes = [...host.querySelectorAll('h1,h2,h3,h4,h5,h6')]
  headings.value = nodes.map((node, i) => {
    const level = Number(node.tagName[1])
    while (stack.length && stack[stack.length - 1].level >= level) stack.pop()
    const parents = stack.map(item => item.id)
    node.id = 'part-' + (i + 1)
    stack.push({ level, id: node.id })
    return { level, parents, id: node.id, label: node.textContent || '',
      branch: Number(nodes[i + 1]?.tagName[1]) > level }
  })
}

function scroll() {
  const y = window.scrollY
  if (Math.abs(y - lastY) > 3) bar.value = y < lastY || y < 80 || y + innerHeight >= document.body.scrollHeight - 10
  lastY = y
  const current = headings.value.filter(h => (document.getElementById(h.id)?.getBoundingClientRect().top ?? Infinity) <= 130)
  active.value = current[current.length - 1]?.id || headings.value[0]?.id || ''
}

function save() {
  if (!ready || resume.value > 0) return
  try {
    if (lastY > 100) localStorage.setItem(progressKey, String(lastY))
    else localStorage.removeItem(progressKey)
  } catch { /* 仅当前页面 */ }
}

function jump(id: string) {
  mobile.value = false
  if (headings.value.some(h => h.id === id)) document.getElementById(id)?.scrollIntoView()
  else window.scrollTo({ top: 0 })
}
watch(() => props.params.get('section'), id => jump(id || ''))

async function fetchDetail(slug: string) {
  const response = await fetch('/api/posts/' + encodeURIComponent(slug), { signal: controller.signal, cache: 'no-store' })
  if (!response.ok) throw new Error(response.status === 404 ? '文章不存在或已撤回' : '文章加载失败')
  return response.json()
}

async function load() {
  error.value = ''
  try {
    detail.value = await fetchDetail(props.slug)
    await nextTick()
    const host = content.value
    if (!host || !detail.value) return
    document.title = detail.value.post.title + ' · 米诺瓦尔的法师塔'
    host.replaceChildren(renderMarkdown(detail.value.body, props.posts))
    for (const embed of host.querySelectorAll<HTMLElement>('.embed[data-post]')) {
      const slug = embed.dataset.post!
      if (slug === props.slug || !props.posts.some(p => p.slug === slug)) continue
      try {
        const nested = await fetchDetail(slug)
        embed.append(renderMarkdown(nested.body, props.posts))
      } catch { embed.remove() }
    }
    outline(host)
    await drawDiagrams(host)
    if (controller.signal.aborted) return
    const section = props.params.get('section')
    if (section) { resume.value = 0; jump(section) }
    scroll()
    ready = true
  } catch (e) {
    if (!controller.signal.aborted) error.value = e instanceof Error ? e.message : '文章加载失败'
  }
}

function currentUrl() { return location.href }
function copySection(id: string) {
  copy(location.href.split('#')[0] + articleUrl(props.slug, id))
}
function continueReading() {
  window.scrollTo({ top: resume.value })
  resume.value = 0
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    message.value = '已复制'
  } catch { message.value = '复制失败，请手动复制' }
  clearTimeout(timer)
  timer = window.setTimeout(() => message.value = '', 1800)
}

function handleContent(event: Event) {
  const target = event.target as HTMLElement
  if (target instanceof HTMLImageElement) {
    viewer.value?.open(target, [...document.querySelectorAll<HTMLImageElement>('.reading-body img')])
    return
  }
  if (event.type === 'keydown') return
  const href = target.closest('a')?.getAttribute('href')
  if (href?.startsWith('#') && !href.startsWith('#/')) {
    event.preventDefault()
    document.getElementById(href.slice(1))?.scrollIntoView()
  }
  const tab = target.dataset.tab
  if (tab !== undefined) {
    const group = target.closest('.code-group')
    group?.querySelectorAll<HTMLElement>('.snippet').forEach((s,i) => s.hidden = i !== Number(tab))
    group?.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-pressed', String(b === target)))
  }
  const box = target.closest<HTMLElement>('.snippet')
  if (!box) return
  switch (target.dataset.action) {
    case 'copy': copy(box.querySelector('code')?.textContent || ''); break
    case 'fold': target.textContent = box.classList.toggle('folded') ? '展开' : '收起'; break
    case 'wrap': box.classList.toggle('invert-wrap'); break
    case 'full': box.classList.toggle('full'); target.textContent = box.classList.contains('full') ? '退出' : '全屏'; break
  }
}

function resize(event: PointerEvent) {
  const el = event.currentTarget as HTMLElement
  el.setPointerCapture(event.pointerId)
  const start = width.value
  el.onpointermove = e => width.value = Math.max(160, Math.min(320, start + event.clientX - e.clientX))
  el.onlostpointercapture = () => el.onpointermove = null
}

function escape(event: KeyboardEvent) {
  if (event.key !== 'Escape') return
  mobile.value = false
  content.value?.querySelector<HTMLButtonElement>('.full [data-action=full]')?.click()
}

onMounted(() => {
  load()
  window.addEventListener('scroll', scroll, { passive: true })
  window.addEventListener('pagehide', save)
  window.addEventListener('keydown', escape)
})
onBeforeUnmount(() => {
  save()
  controller.abort()
  clearTimeout(timer)
  window.removeEventListener('scroll', scroll)
  window.removeEventListener('pagehide', save)
  window.removeEventListener('keydown', escape)
  document.title = originalTitle
})
</script>
<template>
  <div v-if="error" class="status" role="alert">{{ error }}
    <button @click="load">重试</button><a :href="back">返回{{ backLabel }}</a>
  </div>
  <div v-else-if="!post" class="status">正在加载正文…</div>
  <div v-else class="reader" :style="{ '--rail': width + 'px', '--measure': prefs.width + 'px' }">
    <aside class="categories" :class="{ closed: !left }">
      <div class="rail-head">
        <strong v-if="left">文章分类</strong>
        <button class="rail-toggle" :aria-label="left ? '收起分类' : '展开分类'"
          :title="left ? '收起分类' : '展开分类'" :aria-expanded="left" @click="left = !left">
          <PanelLeft />
        </button>
      </div>
      <CategoryTree v-if="left" :nodes="tree" :selected="categoryPath(post.category)" :total="posts.length" />
    </aside>
    <article class="reading-body" @click="handleContent" @keydown.enter="handleContent">
      <div class="actions">
        <a :href="back">← {{ backLabel }}</a>
        <button @click="copy(currentUrl())"><Link2 />复制链接</button>
      </div>
      <img v-if="post.cover && !coverFailed" class="banner" :src="'/covers/' + post.cover"
        :alt="post.title" tabindex="0" @error="coverFailed = true" />
      <h1>{{ post.title }}</h1>
      <div class="meta">
        <a v-if="post.author" :href="authorUrl(post.author)">{{ post.author }}</a>
        <time>{{ post.date }}</time>
        <a class="category" :href="postsUrl(categoryPath(post.category))">{{ post.category }}</a>
        <span>{{ post.readingTime }} 分钟阅读</span>
      </div>
      <div v-if="resume > 0" class="actions">
        <button @click="continueReading">继续上次阅读</button>
        <button @click="resume = 0">从头阅读</button>
      </div>
      <div ref="content" class="prose" :class="{ serif: prefs.serif, numbers: prefs.numbers, wrap: prefs.wrap }"
        :style="{ fontSize: prefs.font + 'px', lineHeight: prefs.spacing }"></div>
      <div class="meta">
        <a v-for="tag in post.tags" :key="tag" :href="postsUrl('',tag)">#{{ tag }}</a>
        <span>最后更新 {{ detail?.updated }}</span>
      </div>
      <div class="actions">
        <small>© {{ post.author || '米诺瓦尔的法师塔' }} · 转载请注明出处</small>
        <button @click="copy(currentUrl())">复制链接</button>
      </div>
      <nav class="neighbors">
        <a v-if="index > 0" :href="articleUrl(posts[index-1].slug, '', back)">上一篇 · {{ posts[index-1].title }}</a>
        <a v-if="index >= 0 && posts[index+1]" :href="articleUrl(posts[index+1].slug, '', back)">下一篇 · {{ posts[index+1].title }}</a>
      </nav>
      <a :href="back">返回{{ backLabel }}</a>
    </article>
    <button v-if="mobile" class="scrim" aria-label="关闭面板" @click="mobile = false"></button>
    <aside class="outline" :class="{ mobile, closed: !right }">
      <div class="grip" @pointerdown="resize"></div>
      <div class="rail-head">
        <button @click="settings = !settings"><Settings2 />阅读设置</button>
        <button class="rail-toggle" :aria-label="right ? '收起目录' : '展开目录'"
          :title="right ? '收起目录' : '展开目录'" :aria-expanded="right" @click="right = !right">
          <PanelRight />
        </button>
        <button class="mobile-close" aria-label="隐藏目录" @click="mobile = false"><X /></button>
      </div>
      <div v-if="settings" class="preferences">
        <label>字体<select v-model="prefs.serif"><option :value="false">默认</option><option :value="true">宋体</option></select></label>
        <label>字号 {{ prefs.font }}<input v-model.number="prefs.font" type="range" min="14" max="26" /></label>
        <label>行距 {{ prefs.spacing }}<input v-model.number="prefs.spacing" type="range" min="1.4" max="2.4" step="0.05" /></label>
        <label>宽度 {{ prefs.width }}<input v-model.number="prefs.width" type="range" min="520" max="920" step="20" /></label>
        <label>主题<select :value="mode.key" @change="selectMode(modes[($event.target as HTMLSelectElement).selectedIndex])">
          <option v-for="item in modes" :key="item.key" :value="item.key">{{ item.name }}</option>
        </select></label>
        <label>代码行号<input type="checkbox" v-model="prefs.numbers" /></label>
        <label>代码换行<input type="checkbox" v-model="prefs.wrap" /></label>
        <button @click="prefs = { ...defaults }; selectMode(modes[2])">恢复默认</button>
      </div>
      <strong>文章目录</strong>
      <p v-if="!headings.length">暂无章节</p>
      <div v-for="h in visible" :key="h.id" class="chapter" :class="{ active: active === h.id }"
        :style="{ paddingLeft: Math.min(h.parents.length * 12, 48) + 'px' }">
        <button v-if="h.branch" :aria-expanded="!collapsed.has(h.id)" aria-label="切换子目录"
          @click="collapsed.has(h.id) ? collapsed.delete(h.id) : collapsed.add(h.id)"><ChevronRight /></button>
        <button @click="jump(h.id)">{{ h.label }}</button>
        <button aria-label="复制章节链接" @click="copySection(h.id)"><Link2 /></button>
      </div>
      <button @click="jump('')"><ArrowUp />返回顶部</button>
    </aside>
    <nav v-if="bar && !mobile" class="reading-bar">
      <a :href="back">返回</a>
      <button @click="mobile = true; settings = false"><List />目录</button>
      <button @click="mobile = true; settings = true">Aa</button>
      <button @click="jump('')"><ArrowUp />顶部</button>
    </nav>
    <div v-if="message" role="status" class="notice">{{ message }}</div>
    <ImageViewer ref="viewer" />
  </div>
</template>
