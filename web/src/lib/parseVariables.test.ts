import { describe, expect, it } from 'vitest'
import type { ConfigOutput } from '../api/types'
import { groupByAnchor } from './grouping'
import { parsePaste } from './parseVariables'

describe('parsePaste', () => {
  it('逐行解析 key=value，跳过空行与注释', () => {
    const result = parsePaste(`
# 数据库
spring.datasource.url=jdbc:mysql://db:3306/x

spring.datasource.password=s3cret
    `)
    expect(result.errors).toEqual([])
    expect(result.rows).toEqual([
      { key: 'spring.datasource.url', value: 'jdbc:mysql://db:3306/x' },
      { key: 'spring.datasource.password', value: 's3cret' },
    ])
  })

  it('值里含 = 时只按第一个等号切分', () => {
    const result = parsePaste('app.token=abc=def')
    expect(result.rows[0]).toEqual({ key: 'app.token', value: 'abc=def' })
  })

  it('剥掉 export 前缀与成对引号', () => {
    const result = parsePaste('export app.name="my shop"')
    expect(result.rows[0]).toEqual({ key: 'app.name', value: 'my shop' })
  })

  it('兼容 CRLF 与前后空白', () => {
    const result = parsePaste('a.b=1\r\n  c.d = 2  \r\n')
    expect(result.rows).toEqual([
      { key: 'a.b', value: '1' },
      { key: 'c.d', value: '2' },
    ])
  })

  it('非法 key 与缺等号的行进入 errors，不影响其它行', () => {
    const result = parsePaste('Bad Key=1\noops\nok.key=2')
    expect(result.rows).toEqual([{ key: 'ok.key', value: '2' }])
    expect(result.errors).toHaveLength(2)
    expect(result.errors[0]).toContain('第 1 行')
    expect(result.errors[1]).toContain('第 2 行')
  })

  it('重复 key 以后者为准并提示', () => {
    const result = parsePaste('app.port=8080\napp.port=9090')
    expect(result.rows).toEqual([{ key: 'app.port', value: '9090' }])
    expect(result.errors[0]).toContain('重复')
  })
})

describe('groupByAnchor', () => {
  const output = (id: number, anchor: 'BUILD' | 'DEPLOY', sort: number): ConfigOutput => ({
    id,
    name: `o${id}`,
    format: 'ENV',
    anchor,
    targetPath: '.env',
    template: null,
    enabled: true,
    sort,
  })

  it('按 anchor 分组并按 sort、id 排序', () => {
    const groups = groupByAnchor([output(2, 'DEPLOY', 5), output(1, 'DEPLOY', 1), output(3, 'BUILD', 0)])
    expect(groups.DEPLOY.map((o) => o.id)).toEqual([1, 2])
    expect(groups.BUILD.map((o) => o.id)).toEqual([3])
  })

  it('没有某锚点时给空数组而不是 undefined', () => {
    expect(groupByAnchor([]).BUILD).toEqual([])
  })
})
