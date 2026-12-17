import { onBeforeUnmount, onMounted, ref } from 'vue'

export type Identity = { id: number, nickname: string, role: 'ADMIN' | 'AUTHOR', reviewRequired: boolean }

export function useSession() {
  const account = ref<Identity>()
  const checking = ref(true)
  const pending = ref(false)
  const unavailable = ref(false)
  let channel: BroadcastChannel | undefined
  let request: AbortController | undefined

  async function check() {
    if (pending.value) return
    request?.abort()
    const current = request = new AbortController()
    try {
      const response = await fetch('/api/auth/me', { cache: 'no-store', signal: current.signal })
      if (!response.ok && response.status !== 401 && response.status !== 404) throw new Error()
      const identity = response.ok ? await response.json() : undefined
      if (current.signal.aborted) return
      account.value = identity
      unavailable.value = response.status === 404
    } catch {
      if (current.signal.aborted) return
      account.value = undefined
      unavailable.value = true
    } finally {
      if (!current.signal.aborted) checking.value = false
    }
  }

  async function logout() {
    request?.abort()
    pending.value = true
    try {
      const response = await fetch('/api/auth/logout', { method: 'POST', headers: { 'X-Blog-Request': '1' } })
      if (!response.ok) throw new Error()
      changed()
    } finally {
      pending.value = false
    }
  }

  function changed(identity?: Identity) {
    account.value = identity
    unavailable.value = false
    channel?.postMessage('refresh')
  }

  onMounted(() => {
    if ('BroadcastChannel' in window) {
      channel = new BroadcastChannel('blog-session')
      channel.onmessage = check
    }
    window.addEventListener('focus', check)
    window.addEventListener('pageshow', check)
    check()
  })
  onBeforeUnmount(() => {
    request?.abort()
    channel?.close()
    window.removeEventListener('focus', check)
    window.removeEventListener('pageshow', check)
  })
  return { account, checking, pending, unavailable, changed, logout, cancelCheck: () => request?.abort() }
}
