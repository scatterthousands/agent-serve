import { deepEqual, equal, rejects } from 'node:assert/strict'
import { test } from 'node:test'
import { readSse } from '../src/sse.ts'

async function collect(chunks: Uint8Array[]) {
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      chunks.forEach((chunk) => controller.enqueue(chunk))
      controller.close()
    },
  })
  return Array.fromAsync(readSse(stream))
}

const encoder = new TextEncoder()

test('decodes SSE frames after proxy-style byte splitting, including UTF-8 and CRLF', async () => {
  const frames = ': keep-alive\r\n\r\nevent: token\r\ndata: {"text":"退货"}\r\n\r\nevent: done\ndata: {"pending":null}\n\n'
  const bytes = encoder.encode(frames)
  const chunks = Array.from(bytes, (byte) => Uint8Array.of(byte))

  deepEqual(await collect(chunks), [
    { event: 'token', data: { text: '退货' } },
    { event: 'done', data: { pending: null } },
  ])
})

test('joins multiple data lines and drops incomplete events on disconnect', async () => {
  const input = 'data: {\rdata: "ok": true\rdata: }\r\revent: done\rdata: {"pending":null}\r'
  const events = await collect([encoder.encode(input)])

  deepEqual(events, [{ event: 'message', data: { ok: true } }])
})

test('reports malformed complete JSON and releases the reader', async () => {
  let cancelled = false
  const stream = new ReadableStream<Uint8Array>({
    start(controller) { controller.enqueue(encoder.encode('event: token\ndata: {broken}\n\n')) },
    cancel() { cancelled = true },
  })

  await rejects(Array.fromAsync(readSse(stream)), SyntaxError)
  equal(cancelled, true)
  equal(stream.locked, false)
})
