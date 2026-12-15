<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { CircleUserRound, Menu, Monitor, Moon, Search, Sun, X } from 'lucide-vue-next'
import type { LoadState, PublicPost } from '../types'

const props = defineProps<{ posts: PublicPost[], state: LoadState, listing: boolean }>()
const modes = [
  { key: 'light', name: '浅色', icon: Sun },
  { key: 'dark', name: '深色', icon: Moon },
  { key: 'system', name: '跟随系统', icon: Monitor },
] as const
const root = document.documentElement
const system = matchMedia('(prefers-color-scheme: dark)')
const mode = ref(modes.find(item => item.key === root.dataset.mode) ?? modes[2])
const menu = ref<'theme' | 'mobile' | null>(null)
const header = ref<HTMLElement>()
const dialog = ref<HTMLDialogElement>()
const query = ref('')
const archive = ref(false)
const about = ref<HTMLDialogElement>()
const results = computed(() => {
  const term = query.value.toLowerCase().trim()
  return props.posts.filter(post =>
    [post.title, post.category, post.excerpt, ...post.tags].some(s => s.toLowerCase().includes(term)))
})

function syncTheme() {
  const key = mode.value.key
  root.dataset.mode = key
  root.dataset.theme = key === 'system' ? (system.matches ? 'dark' : 'light') : key
}

function selectMode(item: typeof modes[number]) {
  mode.value = item
  syncTheme()
  try {
    localStorage.setItem('minovale-theme', item.key)
  } catch {
    // 无存储权限时仅当前页面生效
  }
  closeMenu()
}

function closeMenu() {
  if (menu.value) header.value?.querySelector<HTMLButtonElement>('[aria-expanded="true"]')?.focus()
  menu.value = null
}

function openPosts(byDate = false) {
  closeMenu()
  archive.value = byDate
  query.value = ''
  dialog.value?.showModal()
}

function outside(event: Event) {
  if (!header.value?.contains(event.target as Node)) menu.value = null
}

function keyboard(event: KeyboardEvent) {
  if (event.key === 'Escape') closeMenu()
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    openPosts()
  }
}

onMounted(() => {
  system.addEventListener('change', syncTheme)
  document.addEventListener('keydown', keyboard)
  document.addEventListener('pointerdown', outside)
  document.addEventListener('focusin', outside)
})
onBeforeUnmount(() => {
  system.removeEventListener('change', syncTheme)
  document.removeEventListener('keydown', keyboard)
  document.removeEventListener('pointerdown', outside)
  document.removeEventListener('focusin', outside)
})
</script>

<template>
  <header ref="header">
    <div class="bar shell">
      <a class="brand" href="#top" @click="menu = null">米诺瓦尔的法师塔</a>
      <nav class="desktop" aria-label="主导航" @click="menu = null">
        <a href="#top" :aria-current="!listing ? 'page' : undefined">首页</a>
        <a href="#/posts" :aria-current="listing ? 'page' : undefined">文章</a>
        <button @click="openPosts(true)">归档</button>
        <button @click="about?.showModal()">关于</button>
      </nav>
      <button class="search" aria-label="搜索文章" @click="openPosts()">
        <Search /><span class="desktop">搜索</span>
      </button>
      <button class="desktop" :aria-label="'主题：' + mode.name" :aria-expanded="menu === 'theme'"
        @click="menu = menu === 'theme' ? null : 'theme'"><component :is="mode.icon" /></button>
      <button class="desktop profile" @click="closeMenu(); about?.showModal()"><CircleUserRound />站长</button>
      <button class="mobile" aria-label="导航菜单" :aria-expanded="menu === 'mobile'"
        @click="menu = menu === 'mobile' ? null : 'mobile'">
        <X v-if="menu === 'mobile'" /><Menu v-else />
      </button>
      <div v-if="menu" class="panel">
        <nav v-if="menu === 'mobile'" aria-label="手机导航" @click="menu = null">
          <button @click="about?.showModal()"><CircleUserRound />站长</button>
          <a href="#top" :aria-current="!listing ? 'page' : undefined">首页</a>
          <a href="#/posts" :aria-current="listing ? 'page' : undefined">文章</a>
          <button @click="openPosts(true)">归档</button>
          <button @click="about?.showModal()">关于</button>
        </nav>
        <button v-for="item in modes" :key="item.key" :aria-pressed="mode.key === item.key"
          @click="selectMode(item)"><component :is="item.icon" />{{ item.name }}</button>
      </div>
    </div>
  </header>
  <dialog ref="dialog" aria-labelledby="posts-title" @click.self="dialog?.close()">
    <section>
      <div class="heading">
        <strong id="posts-title">{{ archive ? '文章归档' : '搜索公开文章' }}</strong>
        <button aria-label="关闭" @click="dialog?.close()"><X /></button>
      </div>
      <input v-if="!archive" v-model="query" autofocus type="search" aria-label="搜索关键词"
        placeholder="搜索标题、摘要、分类或标签" />
      <p v-if="state === 'loading'">正在读取文章…</p>
      <p v-else-if="state === 'error'">文章列表暂不可用，请关闭后重试。</p>
      <p v-else-if="!results.length">没有找到文章</p>
      <details v-for="post in results" :key="post.slug">
        <summary>{{ post.date }}　{{ post.title }}</summary>
        <p>{{ post.excerpt }}</p>
      </details>
    </section>
  </dialog>
  <dialog ref="about" aria-label="关于本站" @click.self="about?.close()">
    <section>
      <div class="heading">
        <strong>米诺瓦尔的法师塔</strong>
        <button aria-label="关闭" @click="about?.close()"><X /></button>
      </div>
      <p>这里收集我的文章、笔记与尚未完成的思考。</p>
    </section>
  </dialog>
</template>

<style scoped>
header {
  position: sticky;
  top: 0;
  z-index: 10;
  background: var(--bg);
  border-bottom: 1px solid var(--line);
}
.bar, nav, a, button, .heading {
  display: flex;
  align-items: center;
  gap: 8px;
}
.bar {
  position: relative;
  min-height: 68px;
  font-size: 14px;
  color: var(--ink-soft);
}
.brand {
  color: var(--ink);
  font: 700 22px/1.4 var(--serif);
  letter-spacing: .03em;
  margin-right: 32px;
}
button, a {
  background: none;
  border: none;
  padding: 0 9px;
  min-height: 38px;
  border-radius: 6px;
  cursor: pointer;
}
button:hover, a:not(.brand):hover, .search { background: var(--surface); }
[aria-current], [aria-pressed=true], a:hover { color: var(--accent); }
[aria-current] { font-weight: 600; }
[aria-pressed=true] { background: var(--accent-soft); }
.brand { padding: 0; }
svg { width: 18px; height: 18px; }
.search { margin-left: auto; padding-inline: 14px; color: var(--muted); }
.profile svg { width: 24px; height: 24px; }
.mobile { display: none; }
.panel, dialog {
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--bg);
  color: var(--ink);
  box-shadow: 0 6px 24px #0001;
}
.panel {
  position: absolute;
  right: 0;
  top: calc(100% + 6px);
  padding: 8px;
  width: 180px;
  max-height: 75dvh;
  overflow: auto;
}
.panel nav { display: block; border-bottom: 1px solid var(--line); }
.panel button { width: 100%; }
dialog { width: min(540px, 92vw); max-height: 75dvh; padding: 0; }
dialog::backdrop { background: #0005; }
section { padding: 20px; overflow-wrap: anywhere; }
.heading { justify-content: space-between; margin-bottom: 12px; }
input {
  width: 100%;
  padding: 10px;
  margin-bottom: 12px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--surface);
  color: inherit;
  font: inherit;
}
details { border-top: 1px solid var(--line); padding-block: 12px; }
summary { cursor: pointer; }
p { color: var(--muted); }
@media (max-width: 800px) {
  .bar { min-height: 56px; gap: 0; width: calc(100% - 32px); }
  .desktop { display: none; }
  .mobile { display: flex; }
  .brand { font-size: clamp(16px, 5vw, 20px); margin-right: 0; }
  .search { background: none; padding-inline: 10px; }
}
</style>