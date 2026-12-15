<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { fetchPublicPosts } from './api/posts'
import PostRow from './components/PostRow.vue'
import SiteFooter from './components/SiteFooter.vue'
import SiteHeader from './components/SiteHeader.vue'
import { ArrowRight, ArrowUp } from 'lucide-vue-next'
import type { LoadState, PublicPost } from './types'


const posts = ref<PublicPost[]>([])
const state = ref<LoadState>('loading')
const errorMessage = ref('')

let controller: AbortController | null = null

const configuredLimit = Number(import.meta.env.VITE_HOME_POST_LIMIT)
const limit = Number.isSafeInteger(configuredLimit) && configuredLimit > 0 ? configuredLimit : 5
const expanded = ref(false)
const featured = computed(() => posts.value.find(post => post.featured))
const recent = computed(() => expanded.value
  ? posts.value
  : posts.value.filter(post => post !== featured.value).slice(0, limit))

function toggleList() {
  expanded.value = !expanded.value
  window.scrollTo({ top: 0 })
}

async function load(): Promise<void> {
  controller?.abort()
  controller = new AbortController()
  state.value = 'loading'
  errorMessage.value = ''

  try {
    const data = await fetchPublicPosts(controller.signal)
    posts.value = data.items
    state.value = 'ready'
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      return
    }
    state.value = 'error'
    errorMessage.value = error instanceof Error ? error.message : '未知错误'
  }
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <a class="skip-link" href="#latest">跳到正文</a>
  <SiteHeader :posts="posts" :state="state" />
  <main class="shell" id="latest">
    <div v-if="state === 'loading'" class="status" role="status">正在加载文章…</div>
    <div v-else-if="state === 'error'" class="status" role="alert">
      <h1>暂时无法加载文章</h1>
      <p>{{ errorMessage }}</p>
      <button type="button" @click="load">重新加载</button>
    </div>
    <div v-else-if="!posts.length" class="status">暂无公开文章</div>
    <template v-else>
      <PostRow v-if="featured && !expanded" :post="featured" featured />
      <section v-if="recent.length" aria-labelledby="recent-heading">
        <div class="section-heading">
          <h2 id="recent-heading">{{ expanded ? '全部文章' : '最新文章' }}</h2>
          <button v-if="featured || posts.length > limit" :aria-expanded="expanded"
            @click="toggleList">
            {{ expanded ? '收起' : '查看全部' }}
            <ArrowUp v-if="expanded" :size="16" /><ArrowRight v-else :size="16" />
          </button>
        </div>
        <PostRow v-for="post in recent" :key="post.slug" :post="post" />
      </section>
    </template>
  </main>
  <SiteFooter />
</template>
