export async function downloadImage(src: string, signal: AbortSignal) {
  const response = await fetch(src, {
    signal: AbortSignal.any([signal, AbortSignal.timeout(30000)]),
    credentials: 'omit', referrerPolicy: 'no-referrer', mode: 'cors',
  })
  if (!response.ok || !response.body) throw new Error('图片站未返回可用的图片。')
  const type = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase() ?? ''
  const reader = response.body.getReader()
  const limit = 10 * 1024 * 1024
  const chunks: Uint8Array<ArrayBuffer>[] = []
  let size = 0
  try {
    if (!/^image\/(png|jpeg|gif|webp)$/.test(type)) throw new Error('仅支持 PNG、JPEG、GIF 和 WebP 图片。')
    if (Number(response.headers.get('content-length')) > limit) throw new Error('单张图片不能超过 10 MB。')
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      size += value.byteLength
      if (size > limit) throw new Error('单张图片不能超过 10 MB。')
      chunks.push(value)
    }
    return new File(chunks, 'image', { type })
  } finally {
    void reader.cancel().catch(() => {})
  }
}

export type ImageOptions = { mode: 'original' | 'compress' | 'webp', quality: number, keep: boolean }

export function imageOptions(owner: number): ImageOptions {
  try {
    const saved = JSON.parse(localStorage.getItem('image-upload.' + owner) || 'null')
    if (saved && ['original', 'compress', 'webp'].includes(saved.mode) &&
        Number.isInteger(saved.quality) && saved.quality >= 40 && saved.quality <= 100 &&
        typeof saved.keep === 'boolean') return saved
  } catch { /* 存储不可用时沿用默认上传方式 */ }
  return { mode: 'original', quality: 85, keep: true }
}

export function originalImage(src: string) {
  const url = new URL(src, location.href)
  if (url.origin !== location.origin ||
      !/^\/api\/library\/images\/\d+\/[\da-f-]{36}\/[\da-f-]{36}(\.(png|jpeg|gif|webp)){2}$/.test(url.pathname)) return src
  url.pathname = url.pathname.slice(0, url.pathname.lastIndexOf('.'))
  return url.href
}

export async function imageBody(file: File, options: ImageOptions): Promise<Blob | FormData> {
  if (options.mode === 'original' || file.type === 'image/gif') return file
  // Canvas 只会输出一帧，跳过动画 WebP 和 APNG。
  const bytes = new Uint8Array(await file.arrayBuffer())
  const tags = new TextDecoder('latin1').decode(bytes.subarray(0, 32))
  if (tags.startsWith('GIF') || (tags.startsWith('RIFF') && tags.includes('VP8X') && (bytes[20] & 2))) return file
  if (bytes[0] === 137 && tags.slice(1, 4) === 'PNG') {
    const data = new DataView(bytes.buffer)
    for (let pos = 8; pos + 12 <= bytes.length; pos += data.getUint32(pos) + 12) {
      const tag = data.getUint32(pos + 4)
      if (tag === 0x6163544c) return file // acTL
      if (tag === 0x49444154) break // IDAT
    }
  }
  const bitmap = await createImageBitmap(file)
  const canvas = document.createElement('canvas')
  const type = options.mode === 'webp' ? 'image/webp' : file.type
  try {
    if (bitmap.width * bitmap.height > 40000000) throw new Error('图片超过 4000 万像素。')
    const scale = Math.min(1, 2560 / Math.max(bitmap.width, bitmap.height))
    canvas.width = Math.max(1, Math.round(bitmap.width * scale))
    canvas.height = Math.max(1, Math.round(bitmap.height * scale))
    const context = canvas.getContext('2d')
    if (!context) throw new Error('浏览器不支持图片处理。')
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const image = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, type, options.quality / 100))
    if (!image || image.type !== type) throw new Error('浏览器不支持所选格式，请改用原图。')
    if (image.type === file.type && image.size >= file.size) return file
    if (image.size > 10 * 1024 * 1024) throw new Error('处理后的图片超过 10 MB，请降低质量。')
    if (!options.keep) return image
    const body = new FormData()
    body.append('image', image, 'image')
    body.append('original', file, 'original')
    return body
  } finally {
    bitmap.close()
    canvas.width = canvas.height = 0
  }
}
