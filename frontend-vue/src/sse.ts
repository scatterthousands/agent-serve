export interface StreamEvent {
  event: string
  data: unknown
}

export async function* readSse(body: ReadableStream<Uint8Array>): AsyncGenerator<StreamEvent> {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let event = 'message'
  let data: string[] = []

  try {
    while (true) {
      const { done, value } = await reader.read()
      buffer += decoder.decode(value, { stream: !done })
      let lineEnd: number
      while ((lineEnd = buffer.search(/[\r\n]/)) >= 0) {
        const newline = buffer[lineEnd]
        // A CRLF sequence may be split between network chunks.
        if (!done && newline === '\r' && lineEnd === buffer.length - 1) break
        const line = buffer.slice(0, lineEnd)
        const offset = newline === '\r' && buffer[lineEnd + 1] === '\n' ? 2 : 1
        buffer = buffer.slice(lineEnd + offset)

        if (line === '') {
          if (data.length) yield { event, data: JSON.parse(data.join('\n')) }
          event = 'message'
          data = []
          continue
        }
        if (line.startsWith(':')) continue
        const colon = line.indexOf(':')
        const field = colon === -1 ? line : line.slice(0, colon)
        const value = colon === -1 ? '' : line.slice(colon + 1).replace(/^ /, '')
        if (field === 'event') event = value
        if (field === 'data') data.push(value)
      }
      if (done) return
    }
  } finally {
    await reader.cancel().catch(() => undefined)
    reader.releaseLock()
  }
}
