<script setup lang="ts">
import { defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Eye, EyeOff, LoaderCircle, LogOut } from 'lucide-vue-next'
import { mode, modes, selectMode, syncTheme, system } from '../lib/theme'

import { useSession } from '../lib/session'

const Library = defineAsyncComponent(() => import('./Library.vue'))
const props = defineProps<{ workspace?: boolean }>()
const { logout: endSession, account, checking, pending, unavailable: offline, changed, cancelCheck } = useSession()
const username = ref('')
const password = ref('')
const code = ref('')
const needsCode = ref(false)
const visible = ref(false)
const remember = ref(false)
const error = ref('')
const passwordField = ref<HTMLInputElement>()
const unavailable = '登录服务暂不可用，请稍后重试。'
watch(account, identity => {
  if (identity) {
    username.value = password.value = code.value = error.value = ''
    needsCode.value = remember.value = visible.value = false
  }
  const title = identity ? (identity.role === 'ADMIN' ? '知识库' : '创作中心') : props.workspace ? '页面不存在' : '登录知识库'
  document.title = title + ' · 米诺瓦尔的法师塔'
}, { immediate: true })

async function submit() {
  if (pending.value || !username.value.trim() || !password.value) return
  cancelCheck()
  pending.value = true
  error.value = ''
  try {
    const response = await fetch('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ username: username.value.trim(), password: password.value, remember: remember.value, code: code.value }),
    })
    if (response.status === 401) {
      const factor = response.headers.get('X-Blog-Factor')
      needsCode.value = Boolean(factor)
      code.value = ''
      if (factor) {
        error.value = factor === 'REQUIRED' ? '请输入验证器中的六位动态码。' : '动态码无效或已使用，请重试。'
        visible.value = false
        return
      }
      error.value = '用户名或密码不正确，或账号已停用。'
      password.value = ''
      passwordField.value?.focus()
    } else if (response.ok) {
      changed(await response.json())
    } else throw new Error()
  } catch {
    error.value = unavailable
  } finally {
    pending.value = false
  }
}

async function logout() {
  error.value = ''
  try {
    await endSession()
    if (props.workspace) location.replace('/')
  } catch {
    error.value = '退出未完成，请重试。'
  }
}

onMounted(() => {
  system.addEventListener('change', syncTheme)
})
onBeforeUnmount(() => {
  system.removeEventListener('change', syncTheme)
})
</script>

<template>
  <Library v-if="account?.role === 'ADMIN'" :name="account.nickname" :pending="pending" :error="error" @logout="logout" />
  <div v-else class="access">
    <header>
      <a href="/"><ArrowLeft :size="17" />返回博客</a>
      <div role="group" aria-label="主题">
        <button v-for="option in modes" :key="option.key" :title="option.name"
          :aria-label="option.name" :aria-pressed="mode.key === option.key" @click="selectMode(option)">
          <component :is="option.icon" :size="17" />
        </button>
      </div>
    </header>
    <main>
      <a class="brand" href="/">米诺瓦尔的法师塔</a>
      <p v-if="checking" role="status">正在确认登录状态…</p>
      <section v-else-if="account">
        <h1>创作中心</h1>
        <p>{{ account.nickname }} · 投稿作者</p>
        <p role="status">{{ account.reviewRequired ? '可管理自己的稿件，发布和更新需送审。' : '可管理自己的稿件，发布和更新无需送审。' }}</p>
        <p v-if="error || offline" role="alert">{{ error || unavailable }}</p>
        <button class="primary" :disabled="pending" @click="logout"><LogOut :size="17" />退出登录</button>
      </section>
      <p v-else-if="workspace" role="status">404 · 页面不存在</p>
      <form v-else method="post" @submit.prevent="submit">
        <h1>登录知识库</h1>
        <label for="login-name">用户名</label>
        <input id="login-name" v-model="username" name="username" required maxlength="64"
          autocomplete="username" autocapitalize="none" spellcheck="false" />
        <label for="login-password">密码</label>
        <div class="password">
          <input id="login-password" v-model="password" name="password" required ref="passwordField"
            :type="visible ? 'text' : 'password'" autocomplete="current-password" />
          <button type="button" :aria-label="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible">
            <EyeOff v-if="visible" :size="18" /><Eye v-else :size="18" />
          </button>
        </div>
        <template v-if="needsCode">
          <label for="login-code">动态验证码</label>
          <input id="login-code" v-model="code" inputmode="numeric" autocomplete="one-time-code"
            required pattern="[0-9]{6}" maxlength="6" />
        </template>
        <label class="remember"><input v-model="remember" type="checkbox" />记住当前设备（7 天）</label>
        <p v-if="error || offline" role="alert">{{ error || unavailable }}</p>
        <button class="primary" :disabled="pending || !username.trim() || !password">
          <LoaderCircle v-if="pending" class="spinner" :size="17" />{{ pending ? '正在登录…' : '登录' }}
        </button>
      </form>
    </main>
  </div>
</template>

<style scoped>
.access { min-height: 100dvh; display: flex; flex-direction: column; background: var(--surface); }
header, header div, header a, button, .remember { display: flex; align-items: center; gap: 7px; }
header { justify-content: space-between; padding: 20px clamp(16px, 4vw, 60px); color: var(--muted); font-size: 14px; }
header div { border: 1px solid var(--line); border-radius: 8px; padding: 3px; background: var(--bg); gap: 2px; }
button { border: 0; padding: 0; cursor: pointer; justify-content: center; border-radius: 6px; background: none; }
header button { width: 34px; height: 32px; }
[aria-pressed=true] { color: var(--accent-hover); background: var(--accent-soft); }
header a:hover, button:hover { color: var(--accent-hover); }
main { flex: none; width: min(400px, 100% - 32px); margin: auto; padding: 24px 0 100px; }
.brand { display: block; text-align: center; font: 700 26px/1.5 var(--serif); letter-spacing: .04em; margin-bottom: 24px; }
form, section { background: var(--bg); border: 1px solid var(--line); border-radius: 8px; padding: clamp(22px, 5vw, 34px); }
h1 { font-size: 20px; margin-bottom: 24px; }
label { display: block; font-size: 14px; font-weight: 500; margin: 18px 0 7px; }
input:not([type=checkbox]) {
  display: block; width: 100%; height: 44px; padding: 0 12px; border: 1px solid var(--line-strong);
  background: var(--bg); color: inherit; border-radius: 6px; font: inherit; font-size: 16px;
}
input:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
.password { position: relative; }
#login-password { padding-right: 44px; }
.password button { position: absolute; top: 0; right: 0; width: 44px; height: 44px; color: var(--muted); }
.remember { cursor: pointer; color: var(--ink-soft); font-weight: 400; }
.remember input { margin: 0; width: 16px; height: 16px; accent-color: var(--accent); }
.primary { width: 100%; margin-top: 24px; min-height: 44px; background: var(--accent-hover); color: var(--bg); font-weight: 600; }
.primary:hover { color: var(--bg); background: var(--accent); }
.primary:disabled { opacity: .65; cursor: default; }
[role=alert] { color: light-dark(#ad3030, #ffa8a8); font-size: 14px; }
[role=status] { color: var(--muted); font-size: 14px; }
.spinner { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
