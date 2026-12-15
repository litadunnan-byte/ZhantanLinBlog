<script setup lang="ts">
import { ref, watch } from 'vue'
import { ChevronRight } from 'lucide-vue-next'
import { includesCategory, postsUrl, type Branch } from '../lib/catalog'

const props = defineProps<{ nodes: Map<string, Branch>, selected: string, total?: number }>()
const open = ref(new Set<string>())
watch(() => props.selected, selected => {
  for (const node of props.nodes.values()) {
    if (includesCategory(selected, node.path)) open.value.add(node.path)
  }
}, { immediate: true })

function toggle(path: string) {
  if (open.value.has(path)) open.value.delete(path)
  else open.value.add(path)
}
</script>

<template>
  <ul>
    <li v-if="total !== undefined">
      <a :href="postsUrl()" :aria-current="!selected ? 'page' : undefined">全部文章 <small>{{ total }}</small></a>
    </li>
    <li v-for="node in nodes.values()" :key="node.path">
      <div>
        <button v-if="node.children.size" :aria-expanded="open.has(node.path)"
          :aria-label="'展开或收起' + node.name" @click="toggle(node.path)">
          <ChevronRight :size="15" />
        </button>
        <a :href="postsUrl(node.path)" :aria-current="selected === node.path ? 'page' : undefined">
          {{ node.name }} <small>{{ node.count }}</small>
        </a>
      </div>
      <CategoryTree v-if="node.children.size && open.has(node.path)" :nodes="node.children" :selected="selected" />
    </li>
  </ul>
</template>

<style scoped>
ul { list-style: none; padding: 0; margin: 0; }
ul ul { padding-left: 14px; }
div { display: flex; align-items: center; position: relative; }
button { position: absolute; left: 0; padding: 11px 6px; color: var(--ink-soft); }
[aria-expanded=true] svg { transform: rotate(90deg); }
a {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
  gap: 8px;
  padding: 9px 12px 9px 28px;
  font-size: 14px;
  border-radius: 4px;
  overflow-wrap: anywhere;
}
small { color: var(--muted); font-variant-numeric: tabular-nums; }
a:hover { background: var(--line); }
[aria-current] { color: var(--accent-hover); background: var(--accent-soft); font-weight: 600; }
</style>
