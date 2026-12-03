// @vitest-environment node
import { describe, expect, it } from 'vitest'
import type { UserConfig } from 'vite'
import config from './vite.config'

const resolved = config as UserConfig
const outDir = String(resolved.build?.outDir ?? '').replace(/\\/g, '/')
const proxy = resolved.server?.proxy?.['/api']

describe('vite 构建配置', () => {
  it('产物落到后端静态目录，且随构建清空', () => {
    expect(outDir.endsWith('backend/src/main/resources/static')).toBe(true)
    expect(resolved.build?.emptyOutDir).toBe(true)
  })

  it('开发代理把 /api 指向 8080', () => {
    expect(typeof proxy === 'object' && proxy !== null ? String(proxy.target) : '').toBe(
      'http://localhost:8080',
    )
  })
})
