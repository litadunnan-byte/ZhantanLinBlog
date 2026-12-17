import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

// Windows 上 esbuild 处理大模块时需要可写的临时目录。
if (process.platform === 'win32') {
  const temp = resolve('node_modules/.cache/esbuild')
  mkdirSync(temp, { recursive: true })
  process.env.TEMP = process.env.TMP = temp
}

const { build } = await import('vite')
await build()
