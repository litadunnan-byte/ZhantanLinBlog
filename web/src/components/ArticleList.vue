<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronLeft, ChevronRight, ListFilter, X } from 'lucide-vue-next'
import { buildTree, categoryPath, includesCategory, postsUrl } from '../lib/catalog'
import type { PublicPost } from '../types'
import CategoryTree from './CategoryTree.vue'
import PostRow from './PostRow.vue'

const props = defineProps<{ posts: PublicPost[], params: URLSearchParams }>()
const drawer = ref<HTMLDialogElement>()
const configured = Number(import.meta.env.VITE_POSTS_PER_PAGE)
const size = Number.isSafeInteger(configured) && configured > 0 ? configured : 10
const tree = computed(() => buildTree(props.posts))
const category = computed(() => props.params.get('category') || '')
const tag = computed(() => props.params.get('tag') || '')
const matches = computed(() => props.posts.filter(post =>
  includesCategory(categoryPath(post.category), category.value) &&
  (!tag.value || post.tags.includes(tag.value))))
const last = computed(() => Math.max(1, Math.ceil(matches.value.length / size)))
const page = computed(() => {
  const n = Number(props.params.get('page'))
  return Number.isSafeInteger(n) && n > 0 ? Math.min(last.value, n) : 1
})
const visible = computed(() => matches.value.slice((page.value - 1) * size, page.value * size))
const pages = computed(() => {
  const start = Math.max(1, Math.min(last.value - 4, page.value - 2))
  return Array.from({ length: Math.min(last.value, 5) }, (_, i) => start + i)
})

function pageUrl(n: number) {
  return postsUrl(category.value, tag.value, n)
}

function closeOnLink(event: MouseEvent) {
  if (event.target instanceof Element && event.target.closest('a')) drawer.value?.close()
}
</script>

<template>
  <div class="catalog">
    <aside aria-label="文章分类">
      <strong>分类</strong>
      <CategoryTree :nodes="tree" :selected="category" :total="posts.length" />
    </aside>
    <dialog ref="drawer" aria-label="文章分类" @click.self="drawer?.close()">
      <div @click="closeOnLink">
        <div class="heading">
          <strong>分类</strong>
          <button aria-label="关闭分类" @click="drawer?.close()"><X :size="18" /></button>
        </div>
        <CategoryTree :nodes="tree" :selected="category" :total="posts.length" />
      </div>
    </dialog>
    <section>
      <div class="heading">
        <h1>{{ category || (tag ? '#' + tag : '全部文章') }} <small>共 {{ matches.length }} 篇</small></h1>
        <button class="filter" @click="drawer?.showModal()"><ListFilter :size="16" />分类</button>
      </div>
      <a v-if="tag || !matches.length" class="reset" :href="postsUrl()">返回全部文章</a>
      <p v-if="!matches.length" class="status">没有匹配的公开文章</p>
      <PostRow v-for="post in visible" :key="post.slug" :post="post" :from="pageUrl(page)" />
      <nav v-if="last > 1" aria-label="文章分页">
        <a v-if="page > 1" :href="pageUrl(page - 1)" aria-label="上一页"><ChevronLeft :size="17" /></a>
        <a v-for="n in pages" :key="n" :href="pageUrl(n)" :aria-current="page === n ? 'page' : undefined">{{ n }}</a>
        <a v-if="page < last" :href="pageUrl(page + 1)" aria-label="下一页"><ChevronRight :size="17" /></a>
      </nav>
    </section>
  </div>
</template>

<style scoped>
.catalog { display: grid; grid-template-columns: 228px minmax(0, 1fr); gap: 44px; align-items: start; }
aside, dialog {
  background: var(--surface);
  color: var(--ink);
  border: 1px solid var(--line);
  padding: 16px 10px;
  overflow: auto;
}
aside { position: sticky; top: 96px; max-height: calc(100dvh - 120px); border-radius: 6px; }
strong { display: block; padding: 4px 12px 12px; }
dialog { margin: 0; width: min(86vw, 310px); height: 100dvh; max-height: none; }
dialog::backdrop { background: #0005; }
.heading, nav, nav a { display: flex; align-items: center; }
.heading { justify-content: space-between; gap: 12px; padding-bottom: 18px; }
.heading button { padding: 8px; flex: none; }
.filter { display: none; }
h1 { overflow-wrap: anywhere; }
small { color: var(--muted); font-size: 13px; font-weight: 400; white-space: nowrap; margin-left: 8px; }
.reset { color: var(--accent-hover); display: inline-block; margin-bottom: 16px; }
nav { border-top: 1px solid var(--line); padding-top: 24px; gap: 4px; justify-content: center; }
nav a { justify-content: center; min-width: 36px; height: 36px; border-radius: 6px; }
nav a:hover { background: var(--surface); }
nav a[aria-current] { background: var(--accent); color: var(--bg); }
@media (max-width: 900px) {
  aside { display: none; }
  .catalog { display: block; }
  .filter { display: flex; }
}
</style>
