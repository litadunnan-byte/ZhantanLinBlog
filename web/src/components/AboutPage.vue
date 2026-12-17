<script setup lang="ts">
import { computed } from 'vue'
import { CircleUserRound } from 'lucide-vue-next'
import { articleUrl } from '../lib/catalog'
import { owner, authorUrl } from '../lib/profile'
import type { PublicPost } from '../types'

const props = defineProps<{ posts: PublicPost[], params: URLSearchParams }>()
const author = computed(() => props.params.get('author') || owner.name)
const articles = computed(() => props.posts.filter(p => (p.author || owner.name) === author.value))
const isOwner = computed(() => author.value === owner.name)
</script>

<template>
  <section class="discover about-page">
    <h1>{{ isOwner ? '关于本站' : '作者主页' }}</h1>
    <p v-if="!isOwner && !articles.length">暂无公开文章</p>
    <template v-else>
      <div class="person">
        <img v-if="isOwner && owner.avatar" :src="owner.avatar" alt="" />
        <CircleUserRound v-else :size="48" :stroke-width="1.25" />
        <div>
          <h2>{{ author }}</h2>
          <p v-if="isOwner">{{ owner.bio }}</p>
        </div>
      </div>
      <nav v-if="isOwner && owner.links.length"><a v-for="link in owner.links" :key="link.url" :href="link.url">{{ link.label }}</a></nav>
      <h2>公开文章 <small>{{ articles.length }} 篇</small></h2>
      <a v-for="post in articles" :key="post.slug" class="timeline" :href="articleUrl(post.slug, '', authorUrl(author))">
        <time>{{ post.date }}</time>{{ post.title }}
      </a>
    </template>
  </section>
</template>
