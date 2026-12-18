import { createApp } from 'vue'
import './styles.css'

// 鼠标点击后，普通按键也可能让浏览器重新匹配 :focus-visible。
// 只标记被点击的控件，焦点移走后恢复键盘导航提示。
document.addEventListener('click', event => {
  const control = document.activeElement
  if (!event.detail || !(event.target instanceof Node) || !control?.contains(event.target)) return
  if (control.hasAttribute('data-pointer-focus') || !control.matches('button, a[href], summary, [role="button"]')) return
  control.setAttribute('data-pointer-focus', '')
  control.addEventListener('blur', () => control.removeAttribute('data-pointer-focus'), { once: true })
}, true)

async function mount() {
  const path = location.pathname
  if (path === '/' || path === '/index.html') {
    createApp((await import('./App.vue')).default).mount('#app')
    return
  }

  if (path === '/workspace') {
    createApp((await import('./components/LoginPage.vue')).default, { workspace: true }).mount('#app')
    return
  }

  if (__LOGIN_DIGEST__ && crypto.subtle && /^\/[a-f0-9]{32}\/[a-f0-9]{32}$/.test(path)) {
    const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(path))
    const digest = Array.from(new Uint8Array(bytes), b => b.toString(16).padStart(2, '0')).join('')
    if (digest === __LOGIN_DIGEST__) {
      createApp((await import('./components/LoginPage.vue')).default).mount('#app')
      return
    }
  }

  document.title = '页面不存在'
  document.querySelector('#app')!.innerHTML =
    '<main class="status"><h1>404 · 页面不存在</h1><a href="/">返回博客</a></main>'
}

void mount()
