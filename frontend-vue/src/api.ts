import { readSse } from './sse'

export class ApiError extends Error {
  constructor(message: string, public status: number, public code?: string, public traceId?: string) {
    super(message)
    this.name = 'ApiError'
  }
}

interface Envelope<T> {
  data?: T
  error?: { code: string; message: string }
  traceId?: string
}

async function send(path: string, token: string | null, options: RequestInit = {}) {
  const headers = new Headers(options.headers)
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (options.body) headers.set('Content-Type', 'application/json')
  const response = await fetch(`/api${path}`, { ...options, headers })
  if (response.status === 401 && token) window.dispatchEvent(new Event('smartshop:unauthorized'))
  return response
}

async function apiError(response: Response, payload?: Envelope<unknown>) {
  payload ??= await response.json().catch(() => undefined)
  return new ApiError(
    payload?.error?.message || `请求失败（HTTP ${response.status}）`,
    response.status,
    payload?.error?.code,
    payload?.traceId || response.headers.get('X-Trace-Id') || undefined,
  )
}

export async function api<T>(path: string, token: string | null = null, options?: RequestInit): Promise<T> {
  const response = await send(path, token, options)
  const payload: Envelope<T> | undefined = await response.json().catch(() => undefined)
  if (!response.ok || payload?.error) throw await apiError(response, payload)
  if (!payload || !('data' in payload)) throw new ApiError('服务返回了无法识别的数据。', response.status)
  return payload.data as T
}

export async function* agentStream(path: '/ai/chat' | '/ai/approve', token: string, body: object, signal: AbortSignal) {
  const response = await send(path, token, { method: 'POST', body: JSON.stringify(body), signal, headers: { Accept: 'text/event-stream' } })
  if (!response.ok) throw await apiError(response)
  if (!response.body || !response.headers.get('Content-Type')?.includes('text/event-stream')) {
    throw new ApiError('客服服务未返回消息流。', response.status)
  }
  yield* readSse(response.body)
}

export function requestBody(method: 'POST' | 'PATCH' | 'PUT', data: object): RequestInit {
  return { method, body: JSON.stringify(data) }
}

export function errorText(error: unknown) {
  if (error instanceof ApiError) return error.traceId ? `${error.message}（追踪 ${error.traceId}）` : error.message
  if (error instanceof TypeError) return '暂时无法连接服务，请检查网络后重试。'
  return error instanceof Error ? error.message : '操作失败，请重试。'
}
