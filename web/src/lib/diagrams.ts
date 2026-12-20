import DOMPurify from 'dompurify'

let nextId = 0
async function loadMermaid() {
  const { default: mermaid } = await import('mermaid')
  mermaid.initialize({
    startOnLoad: false, securityLevel: 'strict', suppressErrorRendering: true,
    htmlLabels: false, flowchart: { htmlLabels: false },
  })
  return mermaid
}
let engine: ReturnType<typeof loadMermaid> | undefined

export async function drawDiagram(el: HTMLElement, source: string) {
  el.setAttribute('aria-busy', 'true')
  el.textContent = '正在绘制图表…'
  try {
    const mermaid = await (engine ??= loadMermaid().catch(error => {
      engine = undefined
      throw error
    }))
    if (!el.isConnected) return
    const { svg } = await mermaid.render('diagram-' + ++nextId, source)
    if (!el.isConnected) return
    const fragment = DOMPurify.sanitize(svg, { RETURN_DOM_FRAGMENT: true, FORBID_TAGS: ['foreignObject'] })
    if (!fragment?.querySelector('svg')) throw new Error()
    el.replaceChildren(fragment)
  } catch {
    const warning = document.createElement('strong')
    warning.textContent = '图表渲染失败，请检查 Mermaid 语法或网络连接。'
    el.replaceChildren(warning, document.createTextNode(source))
  } finally {
    el.removeAttribute('aria-busy')
  }
}

export async function drawDiagrams(host: HTMLElement) {
  for (const el of host.querySelectorAll<HTMLElement>('pre.diagram')) {
    if (!el.isConnected) break
    await drawDiagram(el, el.textContent || '')
  }
}
