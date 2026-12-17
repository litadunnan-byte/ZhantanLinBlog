import { customPinyin, pinyin } from 'pinyin-pro'
import { categoryPath, includesCategory } from './catalog'
import type { PublicPost } from '../types'

// 补充默认词典未识别的多音词。
customPinyin({ '还给': 'huán gěi' })

export type Filters = { q: string, category: string, tag: string, start: string, end: string, order: string }

export function filtersFrom(params: URLSearchParams): Filters {
  return {
    q: params.get('q') || '', category: params.get('category') || '', tag: params.get('tag') || '',
    start: params.get('start') || '', end: params.get('end') || '',
    order: params.get('order') === 'date' ? 'date' : 'score',
  }
}

export function searchUrl(filters: Filters) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(filters)) {
    if (value && !(key === 'order' && value === 'score')) params.set(key, value)
  }
  return params.size ? '#/search?' + params : '#/search'
}

const segmenter = typeof Intl.Segmenter === 'function'
  ? new Intl.Segmenter('zh-CN', { granularity: 'word' }) : null

function terms(query: string) {
  return [...new Set(query.toLowerCase().trim().split(/\s+/).flatMap(term =>
    segmenter && /^\p{Script=Han}+$/u.test(term)
      ? [...segmenter.segment(term)].map(item => item.segment)
      : [term]).filter(Boolean))]
}

type Hit = [number, number]

function field(text: string, weight: number) {
  const plain = text.toLowerCase()
  let phonetic: { full: string, initials: string, positions: number[], short: number[] } | undefined
  function match(term: string): Hit | undefined {
    const at = plain.indexOf(term)
    if (at >= 0) return [at, at + term.length]
    if (!/^[a-z]{2,}$/.test(term) || !/\p{Script=Han}/u.test(text)) return
    if (!phonetic) {
      const positions: number[] = []
      const short: number[] = []
      let full = '', initials = '', offset = 0
      const parts = pinyin(text, { toneType: 'none', type: 'array', nonZh: 'spaced' })
      for (const [i, char] of Array.from(text).entries()) {
        const syllable = /\p{Script=Han}/u.test(char) ? parts[i] || char : char.toLowerCase()
        full += syllable
        initials += syllable[0]
        for (let j = 0; j < syllable.length; j++) positions.push(offset)
        short.push(offset)
        offset += char.length
      }
      phonetic = { full, initials, positions, short }
    }
    for (const [str, map] of [[phonetic.full, phonetic.positions], [phonetic.initials, phonetic.short]] as const) {
      const start = str.indexOf(term)
      if (start >= 0) return [map[start], map[start + term.length - 1] + 1]
    }
  }
  return { text, weight, match }
}

export function buildIndex(posts: PublicPost[], bodies: Map<string, string>) {
  return posts.filter(post => bodies.has(post.slug)).map(post => ({
    post, fields: [
      field(post.title, 10), field([post.category, ...post.tags].join(' · '), 5),
      field(post.excerpt, 3), field(bodies.get(post.slug) || '', 1),
    ],
  }))
}

function fragments(text: string, hits: Hit[], context = false) {
  hits.sort((a, b) => a[0] - b[0])
  let cursor = context ? Math.max(0, (hits[0]?.[0] || 0) - 34) : 0
  const end = context ? Math.min(text.length, cursor + 115) : text.length
  const parts = [{ value: cursor ? '…' : '', hit: false }]
  for (const [a, b] of hits) {
    if (a >= end || b <= cursor) continue
    if (cursor < a) parts.push({ value: text.slice(cursor, a), hit: false })
    parts.push({ value: text.slice(Math.max(cursor, a), b), hit: true })
    cursor = b
  }
  parts.push({ value: text.slice(cursor, end) + (end < text.length ? '…' : ''), hit: false })
  return parts
}

export function search(index: ReturnType<typeof buildIndex>, filters: Filters) {
  const keywords = terms(filters.q)
  return index.flatMap(({ post, fields }) => {
    if (!includesCategory(categoryPath(post.category), filters.category) ||
        (filters.tag && !post.tags.includes(filters.tag)) ||
        (filters.start && post.date < filters.start) || (filters.end && post.date > filters.end)) return []
    let score = 0
    const hits: Hit[][] = fields.map(() => [])
    for (const term of keywords) {
      let found = false
      for (const [i, item] of fields.entries()) {
        const range = item.match(term)
        if (range) {
          found = true
          hits[i].push(range)
          score += item.weight
        }
      }
      if (!found) return []
    }
    const context = hits[3].length && !hits[2].length ? 3 : 2
    return [{ post, score, title: fragments(post.title, hits[0]),
      meta: fragments(fields[1].text, hits[1]), snippet: fragments(fields[context].text, hits[context], true) }]
  }).sort((a, b) => (filters.order === 'score' ? b.score - a.score : 0) || b.post.date.localeCompare(a.post.date))
}
