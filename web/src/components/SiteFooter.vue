<script setup lang="ts">
defineProps<{
  postCount: number
}>()

const year = new Date().getFullYear()
</script>

<template>
  <footer class="site-footer">
    <div class="footer-inner shell">
      <div class="footer-brand">
        <span class="brand-seal small" aria-hidden="true">余</span>
        <div>
          <strong>余白</strong>
          <p>一个以本地 Markdown 为内容源的个人站点。</p>
        </div>
      </div>

      <nav class="footer-links" aria-label="页脚导航">
        <a href="#top">首页</a>
        <a href="#latest">文章</a>
        <a href="#about">关于</a>
      </nav>

      <div class="footer-note">
        <span>KEEP IT SLOW</span>
        <p>{{ postCount }} 篇公开文字 · 无评论，无追踪。</p>
      </div>
    </div>

    <div class="footer-bottom shell">
      <span>© {{ year }} 余白</span>
      <span>用 Markdown 写作，用耐心维护</span>
    </div>
  </footer>
</template>
