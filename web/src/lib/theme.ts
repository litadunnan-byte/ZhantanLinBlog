import { ref } from 'vue'
import { Monitor, Moon, Sun } from 'lucide-vue-next'

const modes = [
  { key: 'light', name: '浅色', icon: Sun },
  { key: 'dark', name: '深色', icon: Moon },
  { key: 'system', name: '跟随系统', icon: Monitor },
] as const
const root = document.documentElement
const system = matchMedia('(prefers-color-scheme: dark)')
const mode = ref(modes.find(item => item.key === root.dataset.mode) ?? modes[2])
function syncTheme() {
  const key = mode.value.key
  root.dataset.mode = key
  root.dataset.theme = key === 'system' ? (system.matches ? 'dark' : 'light') : key
}

function selectMode(item: typeof modes[number]) {
  mode.value = item
  syncTheme()
  try {
    localStorage.setItem('minovale-theme', item.key)
  } catch {
    // 无存储权限时仅当前页面生效
  }
}

export { modes, mode, system, syncTheme, selectMode }
