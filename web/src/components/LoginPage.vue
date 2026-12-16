<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowLeft, Eye, EyeOff, LoaderCircle, LogOut } from 'lucide-vue-next'
import { mode, modes, selectMode, syncTheme, system } from '../lib/theme'

type Identity = { nickname: string, role: 'ADMIN' | 'AUTHOR' }

const account = ref<Identity>()
const username = ref('')
const password = ref('')
const visible = ref(false)
const remember = ref(false)
const pending = ref(false)
const checking = ref(true)
const error = ref('')
const passwordField = ref<HTMLInputElement>()
const unavailable = '登录服务暂不可用，请稍后重试。'
let statusCheck: AbortController | undefined

function show(identity?: Identity) {
  account.value = identity
  const title = identity ? (identity.role === 'ADMIN' ? '知识库' : '创作中心') : '登录知识库'
  document.title = title + ' · 米诺瓦尔的法师塔'
}

async function check() {
  if (pending.value) return
  statusCheck?.abort()
  const request = statusCheck = new AbortController()
  try {
    const response = await fetch('/api/auth/me', { cache: 'no-store', signal: request.signal })
    if (error.value === unavailable) error.value = ''
    if (response.status === 401) show()
    else if (response.ok) show(await response.json())
    else throw new Error()
  } catch {
    if (request.signal.aborted) return
    show()
    error.value = unavailable
  } finally {
    if (!request.signal.aborted) checking.value = false
  }
}

async function submit() {
  if (pending.value || !username.value.trim() || !password.value) return
  statusCheck?.abort()
  pending.value = true
  error.value = ''
  try {
    const response = await fetch('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ username: username.value.trim(), password: password.value, remember: remember.value }),
    })
    if (response.status === 401) {
      error.value = '用户名或密码不正确，或账号已停用。'
      password.value = ''
      passwordField.value?.focus()
    } else if (response.ok) {
      show(await response.json())
      username.value = password.value = ''
      remember.value = visible.value = false
    } else throw new Error()
  } catch {
    error.value = unavailable
  } finally {
    pending.value = false
  }
}

async function logout() {
  statusCheck?.abort()
  pending.value = true
  error.value = ''
  try {
    const response = await fetch('/api/auth/logout', { method: 'POST', headers: { 'X-Blog-Request': '1' } })
    if (!response.ok) throw new Error()
    show()
  } catch {
    error.value = '退出未完成，请重试。'
  } finally {
    pending.value = false
  }
}

onMounted(() => {
  system.addEventListener('change', syncTheme)
  window.addEventListener('focus', check)
  check()
})
onBeforeUnmount(() => {
  statusCheck?.abort()
  system.removeEventListener('change', syncTheme)
  window.removeEventListener('focus', check)
})
</script>

<template>
  <div class="access">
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
        <h1>{{ account.role === 'ADMIN' ? '知识库' : '创作中心' }}</h1>
        <p>{{ account.nickname }} · {{ account.role === 'ADMIN' ? '管理员' : '投稿作者' }}</p>
        <p role="status">已登录，工作区尚未开放。</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <button class="primary" :disabled="pending" @click="logout"><LogOut :size="17" />退出登录</button>
      </section>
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
        <label class="remember"><input v-model="remember" type="checkbox" />记住当前设备（7 天）</label>
        <p v-if="error" role="alert">{{ error }}</p>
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
