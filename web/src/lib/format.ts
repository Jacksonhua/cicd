// 后端返回 LocalDateTime（无时区）。这里按字符串切片展示，不做 new Date() 换算，
// 避免浏览器时区与服务器（Asia/Shanghai）不一致导致"部署时间差 8 小时"。
export function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  const matched = value.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})/)
  if (!matched) {
    return value
  }
  return `${matched[1]}-${matched[2]}-${matched[3]} ${matched[4]}:${matched[5]}`
}

export function formatDuration(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || Number.isNaN(ms)) {
    return '—'
  }
  const seconds = Math.max(0, Math.round(ms / 1000))
  if (seconds < 60) {
    return `${seconds}s`
  }
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) {
    const rest = seconds % 60
    return rest ? `${minutes}m ${rest}s` : `${minutes}m`
  }
  return `${Math.floor(minutes / 60)}h ${minutes % 60}m`
}

export function formatStageDuration(start: string | null, end: string | null): string {
  if (!start) {
    return '—'
  }
  if (!end) {
    return '进行中'
  }
  const startAt = new Date(start).getTime()
  const endAt = new Date(end).getTime()
  return formatDuration(endAt - startAt)
}
