import type { PublicPost } from '../types'

export function postsUrl(category = '', tag = '', page = 1) {
  const params = new URLSearchParams()
  if (category) params.set('category', category)
  if (tag) params.set('tag', tag)
  if (page > 1) params.set('page', String(page))
  return params.size ? '#/posts?' + params : '#/posts'
}

export function categoryPath(category: string) {
  return category.split('/').map(name => name.trim()).filter(Boolean).join('/') || '未分类'
}

export function includesCategory(path: string, parent: string) {
  return !parent || parent === path || path.startsWith(parent + '/')
}

export interface Branch {
  path: string
  name: string
  count: number
  children: Map<string, Branch>
}

export function buildTree(posts: Pick<PublicPost, 'category'>[]) {
  const root = new Map<string, Branch>()
  for (const post of posts) {
    let children = root
    let path = ''
    for (const name of categoryPath(post.category).split('/')) {
      path = path ? path + '/' + name : name
      const node: Branch = children.get(name) ?? { name, path, count: 0, children: new Map() }
      node.count++
      children.set(name, node)
      children = node.children
    }
  }
  return root
}

export function isListUrl(url: string) {
  return /^#\/(posts|archive|search|about)(\?|$)/.test(url) && !url.includes('article=')
}

export function articleUrl(slug: string, section = '', from = '') {
  const params = new URLSearchParams({ article: slug })
  if (section) params.set('section', section)
  if (isListUrl(from)) params.set('from', from)
  return '#/posts?' + params
}
