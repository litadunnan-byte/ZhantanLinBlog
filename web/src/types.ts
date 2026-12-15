export interface PublicPost {
  slug: string
  title: string
  excerpt: string
  date: string
  category: string
  tags: string[]
  author?: string
  cover?: string
  featured: boolean
  readingTime: number
}

export interface PostListResponse {
  items: PublicPost[]
  total: number
}

export type LoadState = 'loading' | 'ready' | 'error'
