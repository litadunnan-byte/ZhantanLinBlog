<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import { ArrowUp, ChevronRight, X } from 'lucide-vue-next'

const props = defineProps<{ body: string, host?: HTMLElement, line: number }>()
const emit = defineEmits<{ jump: [line: number], close: [] }>()
const parser = new MarkdownIt()
const panel = defineModel<'outline' | 'properties' | 'links'>('panel', { required: true })
const folded = ref(new Set<number>())
const width = ref(Number(localStorage.getItem('library.outline.width')) || 248)
// 编辑长文时合并连续输入产生的全文解析，阅读和切回大纲时立即同步。
const outlineBody = ref(props.body)
watch([() => props.body, () => props.host, panel], ([body, host, tab], previous, cleanup) => {
  if (tab !== 'outline') return
  if (host || previous[2] !== tab || previous[1] !== host) {
    outlineBody.value = body
    return
  }
  const timer = window.setTimeout(() => { outlineBody.value = body }, 160)
  cleanup(() => window.clearTimeout(timer))
})
const headings = computed(() => {
  if (panel.value !== 'outline') return []
  const tokens = parser.parse(outlineBody.value, {})
  return tokens.flatMap((token, i) => {
    if (token.type !== 'heading_open' || !token.map) return []
    const label = tokens[i + 1]?.children?.map(child => child.content).join('').trim()
    return [{ line: token.map[0], level: Number(token.tag.slice(1)), label: label || '无标题' }]
  })
})
const rows = computed(() => {
  const parents: number[] = []
  const all = headings.value
  return all.flatMap((item, i) => {
    while (parents.length && all[parents[parents.length - 1]].level >= item.level) parents.pop()
    const hidden = parents.some(index => folded.value.has(index))
    const depth = parents.length
    parents.push(i)
    return hidden ? [] : [{ ...item, i, depth, branch: all[i + 1]?.level > item.level }]
  })
})
const visibleLine = ref(0)
const current = computed(() => {
  const line = props.host ? visibleLine.value : props.line
  return rows.value.filter(row => row.line <= line).pop()?.i
})
function elements(host: HTMLElement) {
  return host.querySelectorAll<HTMLElement>('.prose :is(h1,h2,h3,h4,h5,h6)')
}
watch([() => props.host, headings], ([host, items], _, cleanup) => {
  if (!host) return
  const frame = requestAnimationFrame(() => {
    const nodes = elements(host)
    function track() {
      if (!host) return
      const top = host.getBoundingClientRect().top
      let i = nodes.length - 1
      if (!host.scrollTop || host.scrollTop + host.clientHeight < host.scrollHeight - 1)
        while (i >= 0 && nodes[i].getBoundingClientRect().top > top + 16) i--
      visibleLine.value = items[i]?.line ?? 0
    }
    track()
    host.addEventListener('scroll', track)
    detach = () => host.removeEventListener('scroll', track)
  })
  let detach = () => {}
  cleanup(() => { cancelAnimationFrame(frame); detach() })
}, { immediate: true, flush: 'post' })

function go(i: number) {
  const host = props.host
  if (i >= 0 && outlineBody.value !== props.body) {
    const previous = headings.value[i]
    outlineBody.value = props.body
    // 若增删了标题，优先定位刚才点击的同名标题，避免跳到无关章节。
    if (headings.value[i]?.label !== previous?.label) {
      i = headings.value.findIndex(item => item.label === previous?.label && item.level === previous?.level)
      if (i < 0) return
    }
  }
  const line = headings.value[i]?.line ?? 0
  if (!host) emit('jump', line)
  else {
    const node = elements(host)[i]
    host.scrollTop = node ? host.scrollTop + node.getBoundingClientRect().top - host.getBoundingClientRect().top - 10 : 0
    visibleLine.value = line
  }
}
function saveWidth() { localStorage.setItem('library.outline.width', String(width.value)) }
function resize(event: PointerEvent) {
  if (!(event.currentTarget as HTMLElement).hasPointerCapture(event.pointerId)) return
  width.value = Math.max(200, Math.min(380, window.innerWidth - event.clientX))
}
</script>

<template>
  <aside class="library-outline" aria-label="笔记辅助面板" :style="{ width: width + 'px' }">
    <div class="grip" @pointerdown="($event.currentTarget as HTMLElement).setPointerCapture($event.pointerId)"
      @pointermove="resize" @lostpointercapture="saveWidth()" />
    <div class="tools">
      <button :aria-pressed="panel === 'outline'" @click="panel = 'outline'">大纲</button>
      <button :aria-pressed="panel === 'properties'" @click="panel = 'properties'">属性</button>
      <button :aria-pressed="panel === 'links'" @click="panel = 'links'">反向引用</button>
      <button v-if="panel === 'outline'" title="返回顶部" @click="go(-1)"><ArrowUp /></button>
      <button title="关闭侧栏" @click="emit('close')"><X /></button>
    </div>
    <slot v-if="panel !== 'outline'" />
    <div v-show="panel === 'outline'" class="tree">
      <p v-if="!rows.length">正文暂无标题</p>
      <div v-for="row in rows" :key="row.i" :style="{ paddingLeft: row.depth * 14 + 'px' }">
        <button v-if="row.branch" :aria-expanded="!folded.has(row.i)" :aria-label="folded.has(row.i) ? '展开' : '收起'"
          @click="folded.has(row.i) ? folded.delete(row.i) : folded.add(row.i)"><ChevronRight /></button>
        <button class="label" :aria-current="current === row.i" :title="row.label" @click="go(row.i)">{{ row.label }}</button>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.library-outline { position: relative; flex: none; display: flex; flex-direction: column; background: var(--surface); border-left: 1px solid var(--line); max-width: min(85vw, calc(100vw - 930px)); font-size: 14px; }
.grip { position: absolute; inset: 0 auto 0 -4px; width: 8px; cursor: col-resize; touch-action: none; }
.tools, .tree > div { display: flex; align-items: center; }
.tools { padding: 8px 6px; border-bottom: 1px solid var(--line); font-size: 13px; }
.tools button { padding: 5px 3px; white-space: nowrap; }
.tools button:nth-child(3) { margin-right: auto; }
.tools [aria-pressed=true] { color: var(--accent); background: var(--accent-soft); font-weight: 600; }
.tree { overflow: auto; padding: 10px; }
.tree > div { box-sizing: border-box; width: 100%; }
.tree > div, button { border-radius: 5px; }
button { background: none; color: inherit; border: 0; padding: 5px; cursor: pointer; }
svg { display: block; width: 16px; height: 16px; }
[aria-expanded=true] svg { transform: rotate(90deg); }
.label { text-align: left; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; padding-block: 8px; }
.label:only-child { margin-left: 26px; }
button:hover:not([aria-current=true]) { background: var(--line); }
.label[aria-current=true] { color: var(--accent); background: var(--accent-soft); }
p { text-align: center; color: var(--muted); }
@media(max-width:1150px) {
  .library-outline { position: absolute; inset: 0 0 0 auto; z-index: 3; max-width: 85vw; box-shadow: -6px 0 16px #0001; }
}
</style>
