<script setup lang="ts">
import { formatDot } from '../lib/format'
import type { PublicPost } from '../types'

defineProps<{
  post: PublicPost
  index: number
}>()
</script>

<template>
  <article class="post-row">
    <span class="post-number" aria-hidden="true">{{ String(index + 1).padStart(2, '0') }}</span>

    <div class="post-main">
      <div class="post-meta">
        <span class="post-category">{{ post.category }}</span>
        <span>{{ formatDot(post.date) }}</span>
      </div>
      <h3 class="post-title">{{ post.title }}</h3>
      <p class="post-excerpt">{{ post.excerpt }}</p>
      <ul class="post-tags" aria-label="标签">
        <li v-for="tag in post.tags" :key="tag">#{{ tag }}</li>
      </ul>
    </div>

    <span class="post-time">{{ post.readingTime }} 分钟</span>
  </article>
</template>
