import MarkdownIt from 'markdown-it'

type Note = { source: string, title: string, body: string }
const parser = new MarkdownIt()

function relativePath(source: string, href: string) {
  let path
  try {
    path = decodeURIComponent(href.split(/[?#]/)[0])
  } catch {
    return
  }
  if (!/\.md$/i.test(path) || path.startsWith('/') || path.includes(':')) return
  const parts = source.split('/').slice(0, -1)
  for (const part of path.split('/')) {
    if (part === '..') {
      if (!parts.pop()) return
    } else if (part && part !== '.') parts.push(part)
  }
  return parts.join('/')
}

export function noteResolver(notes: Note[]) {
  const paths = new Set(notes.map(note => note.source))
  const names = new Map<string, string | undefined>()
  for (const { source, title } of notes) {
    const stem = source.split('/').pop()!.replace(/\.md$/i, '')
    for (const key of new Set([stem, title])) names.set(key, names.has(key) ? undefined : source)
  }
  return (value: string) => {
    const name = value.split(/[#|]/)[0].trim().replace(/\.md$/i, '')
    const path = name + '.md'
    return paths.has(path) ? path : names.get(name)
  }
}

export function indexBacklinks<T extends Note>(notes: T[]) {
  const resolve = noteResolver(notes)
  const paths = new Set(notes.map(note => note.source))
  const result = new Map<string, T[]>()
  for (const note of notes) {
    if (!note.body.includes('[')) continue
    const targets = new Set<string>()
    for (const block of parser.parse(note.body, {})) {
      for (const token of block.children ?? []) {
        if (token.type === 'link_open') {
          const path = relativePath(note.source, String(token.attrGet('href') ?? ''))
          if (path && paths.has(path)) targets.add(path)
        } else if (token.type === 'text') {
          for (const match of token.content.matchAll(/\[\[([^\[\]#|\n]+)(?:[#|][^\]\n]*)?\]\]/g)) {
            const target = resolve(match[1])
            if (target) targets.add(target)
          }
        }
      }
    }
    targets.delete(note.source)
    for (const target of targets) {
      const sources = result.get(target) ?? []
      sources.push(note)
      result.set(target, sources)
    }
  }
  return result
}
