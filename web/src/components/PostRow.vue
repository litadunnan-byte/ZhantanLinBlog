<script setup lang="ts">
import { ref, watch } from 'vue'
import { Clock3 } from 'lucide-vue-next'
import { articleUrl, categoryPath, postsUrl } from '../lib/catalog'
import { authorUrl } from '../lib/profile'
import type { PublicPost } from '../types'

const props = defineProps<{ post: PublicPost, featured?: boolean, from?: string }>()
const failed = ref(false)
watch(() => props.post.cover, () => { failed.value = false })
</script>

<template>
  <article :class="featured ? 'feature' : 'post-row'">
    <div class="copy">
      <div v-if="featured" class="pick">本期长文</div>
      <h3><a :href="articleUrl(post.slug, '', from)">{{ post.title }}</a></h3>
      <p v-if="post.excerpt">{{ post.excerpt }}</p>
      <div class="meta">
        <a v-if="post.author" :href="authorUrl(post.author)">{{ post.author }}</a>
        <time :datetime="post.date">{{ post.date }}</time>
        <a class="category" :href="postsUrl(categoryPath(post.category))">{{ categoryPath(post.category) }}</a>
        <a v-for="tag in post.tags" :key="tag" :href="postsUrl('', tag)">#{{ tag }}</a>
        <span class="duration"><Clock3 :size="14" />{{ post.readingTime }} 分钟阅读</span>
      </div>
    </div>
    <a v-if="post.cover && !failed" class="cover-link" :href="articleUrl(post.slug, '', from)" :aria-label="post.title">
      <img :src="'/covers/' + encodeURIComponent(post.cover)"
      alt="" :loading="featured ? 'eager' : 'lazy'" @error="failed = true" />
    </a>
  </article>
</template>
