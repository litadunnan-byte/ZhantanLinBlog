<script setup lang="ts">
import { defineAsyncComponent, computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { fetchPublicPosts } from './api/posts'
import ArchivePage from './components/ArchivePage.vue'
import AboutPage from './components/AboutPage.vue'
import './discover.css'
import ArticleList from './components/ArticleList.vue'
import PostRow from './components/PostRow.vue'
import SiteFooter from './components/SiteFooter.vue'
import SiteHeader from './components/SiteHeader.vue'
import { ArrowRight } from 'lucide-vue-next'
import type { LoadState, PublicPost } from './types'


const SearchPanel = defineAsyncComponent(() => import('./components/SearchPanel.vue'))
const ArticleReader = defineAsyncComponent(() => import('./components/ArticleReader.vue'))
const content = ref<HTMLElement>()
const posts = ref<PublicPost[]>([])
const state = ref<LoadState>('loading')
const errorMessage = ref('')

let controller: AbortController | null = null

const configuredLimit = Number(import.meta.env.VITE_HOME_POST_LIMIT)
const limit = Number.isSafeInteger(configuredLimit) && configuredLimit > 0 ? configuredLimit : 5
const hash = ref(location.hash)
const route = computed(() => hash.value.split('?')[0])
const listing = computed(() => route.value === '#/posts')
const params = computed(() => new URLSearchParams(hash.value.split('?')[1] || ''))
const article = computed(() => listing.value ? params.value.get('article') : null)
const featured = computed(() => posts.value.find(post => post.featured))
const recent = computed(() => posts.value.filter(post => post !== featured.value).slice(0, limit))

function navigate() {
  hash.value = location.hash
  window.scrollTo({ top: 0, behavior: 'instant' })
}

onMounted(() => window.addEventListener('hashchange', navigate))
onBeforeUnmount(() => window.removeEventListener('hashchange', navigate))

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
  <a class="skip-link" href="#latest" @click.prevent="content?.focus()">跳到正文</a>
  <SiteHeader :posts="posts" :state="state" :route="route" />
  <main class="shell" id="latest" ref="content" tabindex="-1" :class="{ wide: listing, reading: article }">
    <div v-if="state === 'loading'" class="status" role="status">正在加载文章…</div>
    <div v-else-if="state === 'error'" class="status" role="alert">
      <h1>暂时无法加载文章</h1>
      <p>{{ errorMessage }}</p>
      <button type="button" @click="load">重新加载</button>
    </div>
    <ArticleReader v-else-if="article" :key="article" :slug="article" :posts="posts" :params="params" />
    <ArchivePage v-else-if="route === '#/archive'" :posts="posts" :params="params" />
    <AboutPage v-else-if="route === '#/about'" :posts="posts" :params="params" />
    <SearchPanel v-else-if="route === '#/search'" :posts="posts" :params="params" />
    <div v-else-if="!posts.length" class="status">暂无公开文章</div>
    <ArticleList v-else-if="listing" :posts="posts" :params="params" />
    <template v-else>
      <PostRow v-if="featured" :post="featured" featured />
      <section v-if="recent.length" aria-labelledby="recent-heading">
        <div class="section-heading">
          <h2 id="recent-heading">最新文章</h2>
          <a href="#/posts">查看全部 <ArrowRight :size="16" /></a>
        </div>
        <PostRow v-for="post in recent" :key="post.slug" :post="post" />
      </section>
    </template>
  </main>
  <SiteFooter />
</template>
