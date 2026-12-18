import './codeHeader.css'

export function codeHeader(language: string, read: () => string) {
  const header = document.createElement('span')
  header.className = 'note-code-header'
  header.contentEditable = 'false'
  const label = document.createElement('span')
  label.textContent = language || '代码'
  const copy = document.createElement('button')
  copy.type = 'button'
  copy.textContent = '复制代码'
  copy.setAttribute('aria-live', 'polite')
  copy.onmousedown = event => event.preventDefault()
  let timer: number | undefined
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(read())
      copy.textContent = '已复制'
    } catch {
      copy.textContent = '复制失败'
    }
    clearTimeout(timer)
    timer = window.setTimeout(() => { copy.textContent = '复制代码' }, 1600)
  }
  header.append(label, copy)
  return header
}
