<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronDown } from 'lucide-vue-next'
import { articleUrl, categoryPath } from '../lib/catalog'
import type { PublicPost } from '../types'

const props = defineProps<{ posts: PublicPost[], params: URLSearchParams }>()
const views = [{key:'year', label:'时间'}, {key:'category', label:'分类'}, {key:'tag', label:'标签'}]
const view = computed(() => views.find(v => v.key === props.params.get('view')) || views[0])
const chosen = computed(() => props.params.get('group'))
const previewSize = 2
const collapsed = ref(new Set<string>())

function toggle(name: string) {
  if (collapsed.value.has(name)) collapsed.value.delete(name)
  else collapsed.value.add(name)
}

function url(key: string, group = '') {
  const params = new URLSearchParams({view: key})
  if (group) params.set('group', group)
  return '#/archive?' + params
}
const groups = computed(() => {
  const map = new Map<string, PublicPost[]>()
  for (const post of props.posts) {
    const keys = view.value.key === 'year' ? [post.date.slice(0, 4)]
      : view.value.key === 'category' ? [categoryPath(post.category)] : [...new Set(post.tags)]
    for (const key of keys) {
      if (!map.has(key)) map.set(key, [])
      map.get(key)!.push(post)
    }
  }
  return [...map].filter(([key]) => !chosen.value || chosen.value === key)
    .map(([name, items]) => {
      const collapsible = view.value.key === 'category' && !chosen.value
      const visible = collapsible ? items.slice(0, previewSize) : items
      return { name, count: items.length, collapsible, visible }
    })
})
</script>

<template>
  <section class="discover archive">
    <div class="lineup">
      <h1>文章归档</h1>
      <small>共 {{ posts.length }} 篇</small>
    </div>
    <nav aria-label="归档视图">
      <a v-for="v in views" :key="v.key" :href="url(v.key)" :aria-current="v.key === view.key ? 'page' : undefined">{{ v.label }}</a>
    </nav>
    <a v-if="chosen" class="more" :href="url(view.key)">← 全部{{ view.label }}</a>
    <p v-if="!groups.length">暂无归档内容</p>
    <div v-else-if="view.key === 'tag' && !chosen" class="tag-grid">
      <a v-for="{ name, count } in groups" :key="name" :href="url('tag', name)">
        <span>{{ name }}</span><small>{{ count }}</small>
      </a>
    </div>
    <template v-else>
      <section v-for="{ name, count, collapsible, visible } in groups" :key="name">
        <div class="group-heading">
          <h2>
            <a v-if="!chosen" :href="url(view.key, name)">{{ name }} <small>{{ count }} 篇</small></a>
            <template v-else>{{ name }} <small>{{ count }} 篇</small></template>
          </h2>
          <button v-if="collapsible" :aria-expanded="!collapsed.has(name)" @click="toggle(name)">
            {{ collapsed.has(name) ? '展开预览' : '收起预览' }}
            <ChevronDown :size="15" />
          </button>
        </div>
        <template v-if="!collapsible || !collapsed.has(name)">
          <a class="timeline" v-for="post in visible" :key="post.slug" :href="articleUrl(post.slug, '', url(view.key, chosen || ''))">
            <time :datetime="post.date">{{ view.key === 'year' ? post.date.slice(5) : post.date }}</time>
            {{ post.title }}
          </a>
        </template>
        <a v-if="collapsible && count > previewSize" class="all-posts" :href="url('category', name)">查看全部 {{ count }} 篇 →</a>
      </section>
    </template>
  </section>
</template>

<style scoped>
.tag-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 22px;
}
.tag-grid a, .group-heading, .group-heading button {
  display: flex;
  align-items: center;
  gap: 8px;
}
.tag-grid a {
  --tone: light-dark(#116953, #71dfbb);
  max-width: 100%;
  padding: 8px 14px;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 9%, var(--bg));
  border: 1px solid color-mix(in srgb, var(--tone) 24%, var(--bg));
  border-radius: 8px;
  font-size: 17px;
  font-weight: 600;
}
.tag-grid a:nth-child(6n+2) { --tone: light-dark(#2856a1, #91bbff); }
.tag-grid a:nth-child(6n+3) { --tone: light-dark(#81429e, #d9a9ff); }
.tag-grid a:nth-child(6n+4) { --tone: light-dark(#944613, #ffb77c); }
.tag-grid a:nth-child(6n+5) { --tone: light-dark(#a32e55, #ff9bbd); }
.tag-grid a:nth-child(6n) { --tone: light-dark(#086479, #77d5ee); }
.tag-grid a:hover, .tag-grid a:focus-visible {
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 16%, var(--bg));
  border-color: var(--tone);
}
.tag-grid small { color: inherit; font-variant-numeric: tabular-nums; }
.all-posts { display: inline-block; margin: 8px 0 0 27px; color: var(--accent-hover); font-size: 14px; }
.group-heading { justify-content: space-between; margin: 26px 0 8px; }
.group-heading h2 { margin: 0; }
.group-heading button { font-size: 14px; gap: 4px; }
.group-heading [aria-expanded=true] svg { transform: rotate(180deg); }
</style>
