<script setup lang="ts">
defineProps<{
  theme: 'light' | 'dark'
}>()

const emit = defineEmits<{
  (event: 'toggle-theme'): void
}>()
</script>

<template>
  <header class="site-header">
    <div class="header-inner shell">
      <a class="brand" href="#top" aria-label="余白首页">
        <span class="brand-seal" aria-hidden="true">余</span>
        <span class="brand-wordmark">
          <strong>余白</strong>
          <small>YUBAI · NOTES &amp; ESSAYS</small>
        </span>
      </a>

      <nav class="main-nav" aria-label="主导航">
        <a href="#top">首页</a>
        <a href="#latest">文章</a>
        <a href="#about">关于</a>
      </nav>

      <button
        class="theme-toggle"
        type="button"
        :aria-label="theme === 'light' ? '切换到深色主题' : '切换到浅色主题'"
        :title="theme === 'light' ? '切换到深色主题' : '切换到浅色主题'"
        @click="emit('toggle-theme')"
      >
        <svg v-if="theme === 'light'" viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
          <circle cx="12" cy="12" r="4.2" fill="none" stroke="currentColor" stroke-width="1.4" />
          <path
            d="M12 2.6v2.2M12 19.2v2.2M2.6 12h2.2M19.2 12h2.2M5.4 5.4l1.6 1.6M17 17l1.6 1.6M18.6 5.4L17 7M7 17l-1.6 1.6"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
          />
        </svg>
        <svg v-else viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
          <path
            d="M20 14.2A8.2 8.2 0 0 1 9.8 4 8.4 8.4 0 1 0 20 14.2Z"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linejoin="round"
          />
        </svg>
      </button>
    </div>
  </header>
</template>
