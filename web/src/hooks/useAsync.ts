import { useEffect, useRef, useState } from 'react'

export interface AsyncResult<T> {
  data: T | null
  loading: boolean
  error: unknown
  reload: () => void
}

// 不引入 React Query：本应用的数据获取都是"进入页面拉一次 + 操作后 reload"，
// 没有跨页面缓存、没有乐观更新、没有并发去重需求。SSE 的增量也不归任何缓存库管。
export function useAsync<T>(load: () => Promise<T>, deps: unknown[]): AsyncResult<T> {
  const loadRef = useRef(load)
  loadRef.current = load

  const [data, setData] = useState<T | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [tick, setTick] = useState(0)

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    setError(null)
    loadRef
      .current()
      .then((value) => {
        if (!cancelled) {
          setData(value)
          setLoading(false)
        }
      })
      .catch((reason: unknown) => {
        if (!cancelled) {
          setError(reason)
          setLoading(false)
        }
      })
    return () => {
      cancelled = true
    }
    // deps 由调用方给出；loadRef 保证回调最新但不触发重跑
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick])

  return { data, loading, error, reload: () => setTick((value) => value + 1) }
}
