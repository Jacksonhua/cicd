import { vi } from 'vitest'

type Listener = (event: Event) => void

export class FakeEventSource {
  static instances: FakeEventSource[] = []

  static install(): void {
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  }

  static latest(): FakeEventSource {
    const instance = FakeEventSource.instances[FakeEventSource.instances.length - 1]
    if (!instance) {
      throw new Error('EventSource 尚未创建')
    }
    return instance
  }

  readonly CONNECTING = 0
  readonly OPEN = 1
  readonly CLOSED = 2
  readonly url: string
  readonly withCredentials = false
  readyState = 1
  onopen: ((event: Event) => void) | null = null
  onerror: ((event: Event) => void) | null = null
  onmessage: ((event: MessageEvent) => void) | null = null

  private readonly listeners = new Map<string, Set<Listener>>()

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
    // 真实 EventSource 的 open 是异步的，这里保持同样时序
    void Promise.resolve().then(() => this.onopen?.(new Event('open')))
  }

  addEventListener(type: string, listener: Listener): void {
    const set = this.listeners.get(type) ?? new Set<Listener>()
    set.add(listener)
    this.listeners.set(type, set)
  }

  removeEventListener(type: string, listener: Listener): void {
    this.listeners.get(type)?.delete(listener)
  }

  close(): void {
    this.readyState = this.CLOSED
  }

  emit(type: string, payload: unknown): void {
    const event = new MessageEvent(type, { data: JSON.stringify(payload) })
    this.listeners.get(type)?.forEach((listener) => listener(event))
  }

  fail(): void {
    this.readyState = this.CLOSED
    this.onerror?.(new Event('error'))
  }
}

export function installFakeEventSource(): void {
  FakeEventSource.install()
}
