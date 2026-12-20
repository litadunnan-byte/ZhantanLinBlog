import type MarkdownIt from 'markdown-it'
import { katex } from '@mdit/plugin-katex'
import 'katex/dist/katex.min.css'

export function withMath(md: InstanceType<typeof MarkdownIt>) {
  return md.use(katex, { throwOnError: false, trust: false, output: 'html' })
}
