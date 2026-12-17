export function formatDot(isoDate: string): string {
  const [year, month, day] = isoDate.split('-')
  return `${year}.${month}.${day}`
}

export function formatChinese(isoDate: string): string {
  const [year, month, day] = isoDate.split('-')
  return `${year} 年 ${Number(month)} 月 ${Number(day)} 日`
}
