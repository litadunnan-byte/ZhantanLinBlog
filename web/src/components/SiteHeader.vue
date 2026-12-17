<script setup lang="ts">
import { defineAsyncComponent, onMounted, onBeforeUnmount, ref } from 'vue'
import { CircleUserRound, LogOut, Library, PenLine, Settings, Menu, Search, X } from 'lucide-vue-next'
import { modes, mode, system, syncTheme, selectMode } from '../lib/theme'
import { useSession } from '../lib/session'
import { owner } from '../lib/profile'
import type { LoadState, PublicPost } from '../types'

defineProps<{ posts: PublicPost[], state: LoadState, route: string }>()
const logoutError = ref(false)
const { account, pending, logout } = useSession()
const menu = ref<'theme' | 'mobile' | 'profile' | null>(null)
const header = ref<HTMLElement>()
const dialog = ref<HTMLDialogElement>()
const SearchPanel = defineAsyncComponent(() => import('./SearchPanel.vue'))
const searching = ref(false)
const links = [
  { href: '#top', name: '首页' }, { href: '#/posts', name: '文章' },
  { href: '#/archive', name: '归档' }, { href: '#/about', name: '关于' },
]

function closeMenu() {
  if (menu.value) header.value?.querySelector<HTMLButtonElement>('[aria-expanded="true"]')?.focus()
  menu.value = null
}

async function signOut() {
  logoutError.value = false
  try {
    await logout()
    closeMenu()
  } catch {
    logoutError.value = true
  }
}

function openPosts() {
  closeMenu()
  searching.value = true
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
        <a v-for="link in links" :key="link.href" :href="link.href"
          :aria-current="(route || '#top') === link.href ? 'page' : undefined">{{ link.name }}</a>
      </nav>
      <button class="search" aria-label="搜索文章" @click="openPosts()">
        <Search /><span class="desktop">搜索</span>
      </button>
      <button class="desktop" :aria-label="'主题：' + mode.name" :aria-expanded="menu === 'theme'"
        @click="menu = menu === 'theme' ? null : 'theme'"><component :is="mode.icon" /></button>
      <button class="desktop profile" :aria-expanded="menu === 'profile'"
        @click="menu = menu === 'profile' ? null : 'profile'">
        <img v-if="owner.avatar && (!account || account.role === 'ADMIN')" :src="owner.avatar" alt="" />
        <CircleUserRound v-else /><span>{{ account?.nickname ?? owner.name }}</span>
      </button>
      <button class="mobile" aria-label="导航菜单" :aria-expanded="menu === 'mobile'"
        @click="menu = menu === 'mobile' ? null : 'mobile'">
        <X v-if="menu === 'mobile'" /><Menu v-else />
      </button>
      <div v-if="menu" class="panel" :class="{ personal: menu !== 'theme' }">
        <section v-if="menu !== 'theme'" aria-label="个人菜单">
          <strong>{{ account?.nickname ?? owner.name }}</strong>
          <template v-if="account">
            <p>{{ account.role === 'ADMIN' ? '站长' : account.reviewRequired ? '投稿作者 · 发布需审核' : '投稿作者 · 可直接发布' }}</p>
            <a href="/workspace"><Library />{{ account.role === 'ADMIN' ? '知识库' : '创作中心' }}</a>
            <button class="desktop" disabled><PenLine />{{ account.role === 'ADMIN' ? '新建笔记' : '新建稿件' }}<small>未开放</small></button>
            <button class="desktop" disabled><Settings />{{ account.role === 'ADMIN' ? '站点设置' : '个人设置' }}<small>未开放</small></button>
            <button :disabled="pending" @click="signOut"><LogOut />退出登录</button>
            <p v-if="logoutError" role="alert">退出失败，请重试。</p>
          </template>
          <template v-else>
            <p>{{ owner.bio }}</p>
            <a v-for="link in owner.links" :key="link.url" :href="link.url" target="_blank" rel="noopener noreferrer">{{ link.label }}</a>
            <a v-if="menu === 'profile'" href="#/about" @click="closeMenu()">关于站长</a>
          </template>
        </section>
        <nav v-if="menu === 'mobile'" aria-label="手机导航" @click="menu = null">
          <a v-for="link in links" :key="link.href" :href="link.href"
          :aria-current="(route || '#top') === link.href ? 'page' : undefined">{{ link.name }}</a>
        </nav>
        <template v-if="menu !== 'profile'">
          <button v-for="item in modes" :key="item.key" :aria-pressed="mode.key === item.key"
            @click="selectMode(item); closeMenu()"><component :is="item.icon" />{{ item.name }}</button>
        </template>
      </div>
    </div>
  </header>
  <dialog ref="dialog" aria-label="搜索公开文章" @click.self="dialog?.close()" @close="searching = false">
    <SearchPanel v-if="searching && state === 'ready'" quick :posts="posts" @close="dialog?.close()" />
    <p v-else>{{ state === 'error' ? '文章列表暂不可用' : '正在加载…' }} <button @click="dialog?.close()">关闭</button></p>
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
.bar, nav, a, button {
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
header img { width: 24px; height: 24px; border-radius: 50%; }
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
.profile span { max-width: 9em; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.personal { width: min(256px, 100%); overflow-wrap: anywhere; }
.personal strong { display: block; padding: 8px 9px 0; }
.personal p { margin: 4px 9px 10px; color: var(--muted); font-size: 13px; line-height: 1.65; }
.personal section + nav { border-top: 1px solid var(--line); }
.personal button:disabled { color: var(--muted); cursor: default; background: none; }
.personal small { margin-left: auto; }
.panel nav { display: block; border-bottom: 1px solid var(--line); }
.panel button { width: 100%; }
dialog { width: min(640px, 92vw); max-height: 75dvh; padding: 0; }
dialog::backdrop { background: #0005; }
@media (max-width: 800px) {
  .bar { min-height: 56px; gap: 0; width: calc(100% - 32px); }
  .desktop { display: none; }
  .mobile { display: flex; }
  .brand { font-size: clamp(16px, 5vw, 20px); margin-right: 0; }
  .search { background: none; padding-inline: 10px; }
}
</style>