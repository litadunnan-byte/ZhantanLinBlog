<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { fetchPublicPosts } from './api/posts'
import PostRow from './components/PostRow.vue'
import SiteFooter from './components/SiteFooter.vue'
import SiteHeader from './components/SiteHeader.vue'
import { formatChinese } from './lib/format'
import type { LoadState, PublicPost } from './types'

type Theme = 'light' | 'dark'

const posts = ref<PublicPost[]>([])
const state = ref<LoadState>('loading')
const errorMessage = ref('')
const theme = ref<Theme>((document.documentElement.dataset.theme as Theme) || 'light')

let controller: AbortController | null = null

const featured = computed<PublicPost | null>(
  () => posts.value.find((post) => post.featured) ?? posts.value[0] ?? null,
)

const recent = computed<PublicPost[]>(() => {
  const featuredSlug = featured.value?.slug
  return featuredSlug ? posts.value.filter((post) => post.slug !== featuredSlug).slice(0, 5) : []
})

const categories = computed(() => {
  const counts = new Map<string, number>()
  for (const post of posts.value) {
    counts.set(post.category, (counts.get(post.category) ?? 0) + 1)
  }
  return [...counts.entries()].map(([name, count]) => ({ name, count }))
})

const year = new Date().getFullYear()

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

function applyTheme(next: Theme): void {
  theme.value = next
  document.documentElement.dataset.theme = next
  try {
    localStorage.setItem('yubai-theme', next)
  } catch {
    // 隐私模式下写入失败不影响使用
  }
}

function toggleTheme(): void {
  applyTheme(theme.value === 'light' ? 'dark' : 'light')
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <div id="top" class="page">
    <a class="skip-link" href="#latest">跳到正文</a>

    <SiteHeader :theme="theme" @toggle-theme="toggleTheme" />

    <main>
      <section class="hero shell">
        <div class="hero-copy">
          <p class="hero-kicker"><span aria-hidden="true"></span>AN INDEPENDENT DIGITAL GARDEN</p>
          <h1 class="hero-title">
            在喧嚣之外，<br />
            保留一片思考的<span class="circled">余白<svg viewBox="0 0 180 70" aria-hidden="true"><path d="M11 41C5 14 60 3 108 7c52 4 74 22 60 43-16 23-101 19-136 3C5 41 4 27 34 15" /></svg></span>
          </h1>
          <p class="hero-lead">
            这里收集我的文章、笔记与尚未完成的思考。<br />
            不追逐热点，只记录那些值得慢慢想清楚的事。
          </p>
          <div class="hero-actions">
            <a class="button" href="#latest">开始阅读</a>
            <a class="text-link" href="#about">关于这个站<span aria-hidden="true">↗</span></a>
          </div>
          <p class="hero-footnote"><span>始于 2024</span><i></i><span>以 Markdown 书写</span><i></i><span>由好奇心驱动</span></p>
        </div>

        <div class="hero-visual">
          <div class="index-card">
            <div class="index-card-head"><span>THE GARDEN INDEX</span><span>{{ year }}</span></div>
            <div class="index-card-body">
              <p class="index-total">
                <strong>{{ state === 'ready' ? String(posts.length).padStart(2, '0') : '··' }}</strong>
                <span>篇公开文字</span>
              </p>
              <ul v-if="state === 'ready'" class="index-list">
                <li v-for="category in categories" :key="category.name">
                  <span>{{ category.name }}</span>
                  <i aria-hidden="true"></i>
                  <b>{{ String(category.count).padStart(2, '0') }}</b>
                </li>
              </ul>
              <p v-else-if="state === 'error'" class="index-offline">索引暂不可用</p>
              <p v-else class="index-offline">正在读取本地内容…</p>
            </div>
            <div class="index-card-foot">
              <span>LOCAL MARKDOWN</span>
              <span>{{ state === 'ready' ? '已同步' : '等待连接' }}</span>
            </div>
          </div>
          <span class="visual-note">IDEAS NEED SPACE</span>
        </div>
      </section>

      <section v-if="state === 'error'" class="shell state-section">
        <div class="state-card">
          <span class="eyebrow">CONNECTION LOST</span>
          <h2>没能读到内容</h2>
          <p>{{ errorMessage }}</p>
          <p class="state-hint">确认后端已在 <code>127.0.0.1:8080</code> 启动，然后重试。</p>
          <button class="button" type="button" @click="load">重新加载</button>
        </div>
      </section>

      <template v-else>
        <section id="latest" class="section shell">
          <div class="section-head">
            <div>
              <span class="eyebrow">EDITOR'S PICK</span>
              <h2>本期长文</h2>
            </div>
            <span class="section-index">NO. 01</span>
          </div>

          <div v-if="state === 'loading'" class="featured skeleton-featured" aria-hidden="true">
            <div class="skeleton skeleton-visual"></div>
            <div class="skeleton-copy">
              <span class="skeleton skeleton-line w-30"></span>
              <span class="skeleton skeleton-line w-80 tall"></span>
              <span class="skeleton skeleton-line w-90"></span>
              <span class="skeleton skeleton-line w-70"></span>
            </div>
          </div>

          <article v-else-if="featured" class="featured">
            <div class="feature-visual" aria-hidden="true">
              <span class="visual-label">LOCAL FIRST,<br />ALWAYS YOURS.</span>
              <div class="file-sheet">
                <span class="file-tab">MARKDOWN</span>
                <p class="file-name">{{ featured.slug }}<em>.md</em></p>
                <div class="file-lines"><i></i><i></i><i></i><i></i><i></i><i></i></div>
                <div class="file-footer"><span>visibility</span><strong>public</strong></div>
              </div>
              <span class="visual-number">01</span>
            </div>

            <div class="featured-copy">
              <div class="post-meta">
                <span class="post-category">{{ featured.category }}</span>
                <span>{{ formatChinese(featured.date) }}</span>
              </div>
              <h3>{{ featured.title }}</h3>
              <p class="featured-excerpt">{{ featured.excerpt }}</p>
              <ul class="post-tags" aria-label="标签">
                <li v-for="tag in featured.tags" :key="tag">#{{ tag }}</li>
              </ul>
              <div class="featured-foot">
                <span>{{ featured.readingTime }} 分钟阅读</span>
                <span class="featured-note">全文页将在下一版接入</span>
              </div>
            </div>
          </article>

          <div v-else class="state-card compact">
            <h2>还没有公开文章</h2>
            <p>在 <code>content/</code> 目录放一篇 <code>visibility: public</code> 的 Markdown，刷新即可看到。</p>
          </div>
        </section>

        <section class="section shell">
          <div class="section-head">
            <div>
              <span class="eyebrow">RECENTLY</span>
              <h2>最近写下</h2>
            </div>
            <span class="section-index">{{ state === 'ready' ? String(posts.length).padStart(2, '0') : '··' }} 篇公开</span>
          </div>

          <div class="content-grid">
            <div class="post-list">
              <template v-if="state === 'loading'">
                <div v-for="index in 3" :key="index" class="post-row skeleton-row" aria-hidden="true">
                  <span class="skeleton skeleton-line w-40"></span>
                  <div class="skeleton-copy">
                    <span class="skeleton skeleton-line w-30"></span>
                    <span class="skeleton skeleton-line w-70 tall"></span>
                  </div>
                </div>
              </template>

              <template v-else>
                <PostRow
                  v-for="(post, index) in recent"
                  :key="post.slug"
                  :post="post"
                  :index="index"
                />
              </template>
              <p v-if="state === 'ready' && recent.length === 0" class="list-note">其余文章还在整理中。</p>
            </div>

            <aside class="sidebar">
              <section class="side-block">
                <span class="eyebrow">EXPLORE BY TOPIC</span>
                <h3>沿着分类漫游</h3>
                <ul class="category-list">
                  <li v-for="category in categories" :key="category.name">
                    <span>{{ category.name }}</span>
                    <b>{{ String(category.count).padStart(2, '0') }}</b>
                  </li>
                </ul>
              </section>

              <section class="side-block side-manifesto">
                <span class="eyebrow">A SMALL MANIFESTO</span>
                <h3>写作原则</h3>
                <ol class="principles">
                  <li><span>01</span>写具体的事，不写正确的废话。</li>
                  <li><span>02</span>允许 unfinished，允许改变想法。</li>
                  <li><span>03</span>工具退后，内容向前。</li>
                </ol>
                <span class="handwritten">slow down &amp; write it down</span>
              </section>

              <section class="side-block">
                <span class="eyebrow">THIS SITE</span>
                <dl class="site-facts">
                  <div><dt>内容源</dt><dd>本地 Markdown</dd></div>
                  <div><dt>索引</dt><dd>Spring Boot + 文件扫描</dd></div>
                  <div><dt>主题</dt><dd>浅色 / 深色</dd></div>
                </dl>
              </section>
            </aside>
          </div>
        </section>
      </template>

      <section id="about" class="about">
        <div class="shell about-inner">
          <div class="about-head">
            <span class="eyebrow">ABOUT THIS GARDEN</span>
            <p class="about-quote">“花园不是完工的建筑，<br />而是一种持续照料的状态。”</p>
          </div>
          <div class="about-copy">
            <p>余白是一个人的写作空间。文章和笔记先写在本地 Markdown 文件里，再由后端解析、建立索引，按可见性分发到公开页面。</p>
            <p>不追逐更新频率，也不设计让人停不下来的信息流。只希望每一篇被留下的文字，都经得起过一段时间再读一遍。</p>
          </div>
        </div>
      </section>
    </main>

    <SiteFooter :post-count="posts.length" />
  </div>
</template>
