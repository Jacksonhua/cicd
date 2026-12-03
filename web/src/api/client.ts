import type { ApiErrorBody } from './types'

export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

export class NetworkError extends Error {
  constructor(message: string, readonly cause?: unknown) {
    super(message)
    this.name = 'NetworkError'
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  body?: unknown
  signal?: AbortSignal
}

// 开发态为空串：请求 /api/...，由 Vite proxy 转给 8080。
// 生产态同源，nginx 与 Spring 都挂在同一个域名下。
const BASE = import.meta.env.VITE_API_BASE ?? ''

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, signal } = options

  let response: Response
  try {
    response = await fetch(BASE + path, {
      method,
      signal,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error
    }
    throw new NetworkError('无法连接后端，请确认服务已启动', error)
  }

  if (response.status === 204) {
    return undefined as T
  }

  const text = await response.text()
  if (!response.ok) {
    throw toApiError(response.status, text)
  }
  return text ? (JSON.parse(text) as T) : (undefined as T)
}

function toApiError(status: number, text: string): ApiError {
  if (text) {
    try {
      const parsed = JSON.parse(text) as Partial<ApiErrorBody>
      if (typeof parsed.code === 'string') {
        return new ApiError(status, parsed.code, parsed.message ?? '')
      }
    } catch {
      // 非 JSON 错误体（nginx 502 页面、代理超时等）走下面的兜底
    }
    return new ApiError(status, `HTTP_${status}`, text.slice(0, 500))
  }
  return new ApiError(status, `HTTP_${status}`, `请求失败（HTTP ${status}）`)
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError || error instanceof NetworkError) {
    return error.message || error.name
  }
  if (error instanceof Error) {
    return error.message
  }
  return '未知错误'
}
