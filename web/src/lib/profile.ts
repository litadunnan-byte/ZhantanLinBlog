// 站点设置接入前仅显示明确配置的公开资料。
export const owner = {
  name: '站长',
  avatar: '',
  bio: '这里收集我的文章、笔记与尚未完成的思考。',
  links: [] as { label: string, url: string }[],
}

export function authorUrl(author?: string) {
  return '#/about?' + new URLSearchParams({ author: author || owner.name })
}
