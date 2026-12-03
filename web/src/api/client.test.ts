import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, NetworkError, errorMessage, request } from './client'

function stubFetch(status: number, body: string | null) {
  const fn = vi.fn().mockResolvedValue(new Response(body, { status }))
  vi.stubGlobal('fetch', fn)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('request', () => {
  it('解析 JSON 成功响应', async () => {
    stubFetch(200, JSON.stringify({ id: 1, name: 'demo' }))
    await expect(request<{ id: number; name: string }>('/api/projects/1')).resolves.toEqual({
      id: 1,
      name: 'demo',
    })
  })

  it('204 返回 undefined，不尝试解析 JSON', async () => {
    stubFetch(204, null)
    await expect(request<void>('/api/projects/1', { method: 'DELETE' })).resolves.toBeUndefined()
  })

  it('把后端 ApiError 结构还原成 ApiError', async () => {
    stubFetch(404, JSON.stringify({ status: 404, code: 'PROJECT_NOT_FOUND', message: '项目不存在: 9' }))
    const error = await request('/api/projects/9').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(404)
    expect((error as ApiError).code).toBe('PROJECT_NOT_FOUND')
    expect((error as ApiError).message).toBe('项目不存在: 9')
  })

  it('非 JSON 错误体退化为 HTTP_{status}', async () => {
    stubFetch(502, '<html>bad gateway</html>')
    const error = (await request('/api/projects').catch((e: unknown) => e)) as ApiError
    expect(error).toBeInstanceOf(ApiError)
    expect(error.code).toBe('HTTP_502')
    expect(error.message).toContain('bad gateway')
  })

  it('网络层失败抛 NetworkError 而不是 ApiError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    const error = (await request('/api/projects').catch((e: unknown) => e)) as Error
    expect(error).toBeInstanceOf(NetworkError)
    expect(error.message).toContain('无法连接后端')
  })

  it('AbortError 原样抛出，方便调用方忽略', async () => {
    const abort = new DOMException('aborted', 'AbortError')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(abort))
    await expect(request('/api/projects')).rejects.toBe(abort)
  })

  it('errorMessage 优先展示后端 message', () => {
    expect(errorMessage(new ApiError(409, 'BUILD_ALREADY_RUNNING', '同项目已有构建在跑'))).toBe(
      '同项目已有构建在跑',
    )
    expect(errorMessage(new NetworkError('无法连接后端，请确认服务已启动'))).toBe(
      '无法连接后端，请确认服务已启动',
    )
    expect(errorMessage('oops')).toBe('未知错误')
  })
})
