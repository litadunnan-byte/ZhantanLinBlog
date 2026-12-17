import type { PostListResponse } from '../types'

export class ApiError extends Error {
  readonly status: number

  constructor(message: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

export async function fetchPublicPosts(signal?: AbortSignal): Promise<PostListResponse> {
  const response = await fetch('/api/posts', {
    signal,
    headers: { Accept: 'application/json' },
  })

  if (!response.ok) {
    let message = `请求失败（HTTP ${response.status}）`
    try {
      const body = (await response.json()) as { message?: string }
      if (body.message) {
        message = body.message
      }
    } catch {
      // 响应不是 JSON 时保留默认提示
    }
    throw new ApiError(message, response.status)
  }

  const body = (await response.json()) as PostListResponse
  if (!Array.isArray(body.items)) {
    throw new ApiError('接口返回格式不正确', response.status)
  }
  return body
}
