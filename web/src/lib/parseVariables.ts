// 与后端 VariableService 的 KEY_PATTERN 保持一致：
// 小写点号命名，段内允许数字与下划线
const KEY_PATTERN = /^[a-z][a-z0-9]*(\.[a-z][a-z0-9_]*)*$/

export interface ParsedVariable {
  key: string
  value: string
}

export interface ParseResult {
  rows: ParsedVariable[]
  errors: string[]
}

function stripQuotes(value: string): string {
  if (value.length >= 2) {
    const first = value[0]
    const last = value[value.length - 1]
    if ((first === '"' || first === "'") && first === last) {
      return value.slice(1, -1)
    }
  }
  return value
}

export function parsePaste(text: string): ParseResult {
  const rows: ParsedVariable[] = []
  const errors: string[] = []
  const seenAt = new Map<string, number>()

  text.split(/\r?\n/).forEach((raw, index) => {
    const lineNo = index + 1
    const line = raw.trim()
    if (line === '' || line.startsWith('#')) {
      return
    }
    const body = line.startsWith('export ') ? line.slice('export '.length).trim() : line
    const equals = body.indexOf('=')
    if (equals <= 0) {
      errors.push(`第 ${lineNo} 行：缺少 key=value 格式`)
      return
    }
    const key = body.slice(0, equals).trim()
    const value = stripQuotes(body.slice(equals + 1).trim())
    if (!KEY_PATTERN.test(key)) {
      errors.push(`第 ${lineNo} 行：key "${key}" 必须是小写点号命名`)
      return
    }
    const previousLine = seenAt.get(key)
    if (previousLine !== undefined) {
      errors.push(`第 ${lineNo} 行：key "${key}" 与第 ${previousLine} 行重复，以后者为准`)
    }
    seenAt.set(key, lineNo)

    const existing = rows.findIndex((row) => row.key === key)
    if (existing >= 0) {
      rows[existing] = { key, value }
    } else {
      rows.push({ key, value })
    }
  })

  return { rows, errors }
}
