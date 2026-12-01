<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { Bot, CheckCircle2, CircleAlert, Clock3, Package, Plus, RefreshCw, Send, ShieldCheck, Sparkles, Square, TicketCheck, Wrench } from '@lucide/vue'
import { agentStream, api, ApiError, errorText } from '../api'
import { useAuth } from '../auth'
import { dateTime } from '../format'
import type { AgentResult, Approval, ChatHistory, ChatMessage, Product } from '../types'
import ProductCard from './ProductCard.vue'
import ProductDetails from './ProductDetails.vue'

const { active } = defineProps<{ active: boolean }>()
const draft = defineModel<string>('draft', { required: true })
const auth = useAuth()
const accountSessionKey = `smartshop.chat.${auth.user?.id}`

function identifier() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

const sessionId = ref(sessionStorage.getItem(accountSessionKey) || identifier())
const messages = ref<ChatMessage[]>([])
const pending = ref<Approval | null>(null)
const tools = ref<{ name: string; id: string; status: string; durationMs?: number }[]>([])
const body = ref<HTMLElement | null>(null)
const composer = ref<HTMLTextAreaElement | null>(null)
const selected = ref<Product | null>(null)
const syncing = ref(false)
const running = ref(false)
const error = ref('')
const lastRequest = ref<{ message: string; requestId: string } | null>(null)
let request: AbortController | null = null
let historyRequest: AbortController | null = null
let loaded = false

const examples = [
  { icon: Sparkles, title: '推荐降噪耳机', text: '帮我推荐 500 元以内支持主动降噪的耳机。' },
  { icon: Package, title: '查询订单物流', text: '帮我查一下订单 ORD-1002 的物流。' },
  { icon: ShieldCheck, title: '咨询或申请退货', text: '订单 ORD-1001 的耳机左边没声音，帮我申请退货。' },
  { icon: TicketCheck, title: '联系人工客服', text: '我要投诉订单 ORD-1001 的商品质量问题，请转人工客服。' },
]
const toolLabels: Record<string, string> = {
  products: '查询商品与库存', search_products: '查询商品与库存', recommend_products: '筛选推荐商品',
  orders: '查找订单', list_orders: '查找订单', get_order: '读取订单详情', order: '读取订单详情',
  logistics: '查询物流轨迹', get_logistics: '查询物流轨迹', rag: '检索售后知识库', knowledge: '检索知识库', search_knowledge: '检索知识库',
  check_return: '校验退货资格', return_eligibility: '校验退货资格', create_return: '提交售后申请', create_ticket: '创建服务工单',
}
const isTicket = computed(() => pending.value?.kind.toLowerCase().includes('ticket'))

function saveSession() {
  sessionStorage.setItem(accountSessionKey, sessionId.value)
}

async function scrollConversation() {
  await nextTick()
  if (body.value) body.value.scrollTop = body.value.scrollHeight
}

async function syncHistory() {
  if (!auth.token || running.value || syncing.value) return
  const controller = new AbortController()
  historyRequest = controller
  syncing.value = true
  try {
    const history = await api<ChatHistory>(`/ai/sessions/${encodeURIComponent(sessionId.value)}`, auth.token, { signal: controller.signal })
    messages.value = history.messages ?? []
    pending.value = history.pending ?? null
    loaded = true
    await scrollConversation()
  } catch (problem) {
    if (controller.signal.aborted) return
    if (problem instanceof ApiError && problem.status === 404) {
      loaded = true
      return
    }
    if (!error.value) error.value = errorText(problem)
  } finally {
    if (historyRequest === controller) syncing.value = false
  }
}

async function run(path: '/ai/chat' | '/ai/approve', payload: object, userMessage?: string) {
  if (!auth.token || running.value) return
  const token = auth.token
  const controller = new AbortController()
  request = controller
  running.value = true
  tools.value = []
  error.value = ''
  saveSession()

  if (userMessage) messages.value.push({ role: 'user', content: userMessage })
  const assistantIndex = messages.value.push({ role: 'assistant', content: '' }) - 1
  let complete = false
  let failed = false

  try {
    for await (const frame of agentStream(path, token, { sessionId: sessionId.value, ...payload }, controller.signal)) {
      const message = messages.value[assistantIndex]
      if (frame.event === 'token') {
        message.content += (frame.data as { text: string }).text
      } else if (frame.event === 'tool_start') {
        const call = frame.data as { name: string; toolCallId: string }
        tools.value.push({ name: call.name, id: call.toolCallId, status: 'running' })
      } else if (frame.event === 'tool_end') {
        const call = frame.data as { toolCallId: string; status: string; durationMs?: number }
        const entry = tools.value.find((tool) => tool.id === call.toolCallId)
        if (entry) {
          entry.status = call.status
          entry.durationMs = call.durationMs
        }
      } else if (frame.event === 'approval_required') {
        pending.value = frame.data as Approval
      } else if (frame.event === 'error') {
        const issue = frame.data as { message: string; traceId?: string }
        error.value = issue.traceId ? `${issue.message}（追踪 ${issue.traceId}）` : issue.message
        failed = true
      } else if (frame.event === 'done') {
        const result = frame.data as AgentResult
        if (result.message) message.content = result.message
        message.recommendations = result.recommendations
        message.citations = result.citations
        message.aftersale = result.aftersale
        message.ticket = result.ticket
        message.traceId = result.traceId
        if ('pending' in result) pending.value = result.pending
        complete = true
      }
      void scrollConversation()
    }
    if (!complete && !error.value) error.value = '连接提前结束，正在同步会话状态。'
  } catch (problem) {
    error.value = controller.signal.aborted ? '已停止接收，正在同步会话状态。' : errorText(problem)
  } finally {
    running.value = false
    request = null
    const result = messages.value[assistantIndex]
    if (result && !result.content && !result.recommendations?.length && !result.aftersale && !result.ticket) messages.value.splice(assistantIndex, 1)
    for (const tool of tools.value) if (tool.status === 'running') tool.status = 'stopped'
    if (complete && !failed) lastRequest.value = null
    else await syncHistory()
    void scrollConversation()
  }
}

function sendMessage() {
  const message = draft.value.trim()
  if (!message || running.value || syncing.value || pending.value) return
  const payload = { message, requestId: identifier() }
  lastRequest.value = payload
  draft.value = ''
  void run('/ai/chat', payload, message)
}

function retryMessage() {
  const payload = lastRequest.value
  if (!payload || pending.value) return
  const previous = messages.value.at(-1)
  void run('/ai/chat', payload, previous?.role === 'user' && previous.content === payload.message ? undefined : payload.message)
}

function approve(approved: boolean) {
  if (!pending.value || syncing.value || running.value) return
  void run('/ai/approve', { approvalId: pending.value.approvalId, approved })
}

function startOver() {
  if (running.value || syncing.value) return
  sessionId.value = identifier()
  saveSession()
  messages.value = []
  pending.value = null
  tools.value = []
  lastRequest.value = null
  error.value = ''
  draft.value = ''
}

async function prefill(text: string) {
  draft.value = text
  await nextTick()
  composer.value?.focus()
}

function shortcut(event: KeyboardEvent) {
  if (event.isComposing || event.shiftKey) return
  event.preventDefault()
  sendMessage()
}

watch(() => active, (visible) => {
  if (visible && !loaded && sessionStorage.getItem(accountSessionKey)) void syncHistory()
}, { immediate: true })

onUnmounted(() => {
  request?.abort()
  historyRequest?.abort()
})
</script>

<template>
  <section aria-labelledby="chat-heading">
    <header class="section-heading page-heading">
      <div><h1 id="chat-heading">AI 客服</h1><p>选购咨询、实时订单查询和售后一站处理。</p></div>
      <button class="button secondary" type="button" :disabled="running || syncing" @click="startOver"><Plus :size="17" /> 新建会话</button>
    </header>
    <div class="chat-layout">
      <section class="panel conversation" aria-label="客服对话" :aria-busy="syncing">
        <header class="conversation-head"><span class="feature-icon"><Bot :size="23" /></span><div><strong>SmartShop 助手</strong><small>{{ syncing ? '同步会话中' : running ? '处理中' : '智能客服' }}</small></div></header>
        <div ref="body" class="conversation-body" aria-live="polite">
          <div v-if="!messages.length && !running" class="chat-welcome">
            <span class="feature-icon"><Sparkles :size="24" /></span>
            <h2>今天需要什么帮助？</h2>
            <p>说说你在找的商品、订单或售后问题。</p>
          </div>
          <article v-for="(message, index) in messages" v-show="message.content || message.recommendations?.length || message.aftersale || message.ticket" :key="index" class="chat-message" :class="message.role">
            <span v-if="message.role === 'assistant'" class="avatar"><Bot :size="17" /></span>
            <div class="message-content">
              <p v-if="message.content" class="bubble">{{ message.content }}</p>
              <div v-if="message.recommendations?.length" class="recommendations" aria-label="商品推荐">
                <ProductCard v-for="product in message.recommendations" :key="product.sku" :product="product" compact @open="selected = $event" />
              </div>
              <details v-if="message.citations?.length" class="citations">
                <summary>知识来源（{{ message.citations.length }}）</summary>
                <ul><li v-for="(citation, index) in message.citations" :key="`${citation.source}-${index}`"><strong>{{ citation.title }}</strong> · {{ citation.source }}<p v-if="citation.excerpt">{{ citation.excerpt }}</p></li></ul>
              </details>
              <a v-if="message.aftersale" class="result-link" href="#returns"><CheckCircle2 :size="18" /> 查看售后申请 {{ message.aftersale.id }}</a>
              <a v-if="message.ticket" class="result-link" href="#tickets"><TicketCheck :size="18" /> 查看服务工单 {{ message.ticket.id }}</a>
              <small v-if="message.traceId" class="trace">追踪 {{ message.traceId }}</small>
            </div>
          </article>
          <p v-if="running && !messages.at(-1)?.content" class="subtle-state" role="status">正在处理请求…</p>
          <section v-if="pending" class="approval" aria-label="待确认操作">
            <div class="approval-heading"><ShieldCheck :size="21" /><h3>{{ isTicket ? '确认提交工单' : '确认提交退货申请' }}</h3></div>
            <p v-if="pending.description">{{ pending.description }}</p>
            <dl>
              <template v-if="pending.orderId"><dt>订单</dt><dd>{{ pending.orderId }}</dd></template>
              <template v-if="pending.orderItemId"><dt>订单明细</dt><dd>{{ pending.orderItemId }}</dd></template>
              <template v-if="pending.reason"><dt>原因</dt><dd>{{ pending.reason }}</dd></template>
              <dt>有效期至</dt><dd>{{ dateTime(pending.expiresAt) }}</dd>
            </dl>
            <div class="actions"><button class="button primary" type="button" :disabled="running || syncing" @click="approve(true)">确认提交</button><button class="button secondary" type="button" :disabled="running || syncing" @click="approve(false)">取消申请</button></div>
          </section>
          <div v-if="error" class="chat-error" role="alert">
            <p><CircleAlert :size="17" /> {{ error }}</p>
            <div class="actions">
              <button class="button secondary" type="button" :disabled="syncing || running" @click="error = ''; syncHistory()"><RefreshCw :size="15" /> 同步会话</button>
              <button v-if="lastRequest && !pending" class="button secondary" type="button" :disabled="syncing || running" @click="retryMessage">重试上条消息</button>
            </div>
          </div>
        </div>
        <form class="composer" @submit.prevent="sendMessage">
          <textarea ref="composer" v-model="draft" maxlength="4000" rows="2" aria-label="客服消息" :placeholder="pending ? '请先处理待确认的申请' : '输入你的问题…'" :disabled="!!pending" @keydown.enter="shortcut"></textarea>
          <button v-if="running" class="button secondary" type="button" @click="request?.abort()"><Square :size="15" /> 停止接收</button>
          <button v-else class="button primary" type="submit" :disabled="!draft.trim() || syncing || !!pending"><Send :size="17" /> 发送</button>
        </form>
      </section>
      <aside class="chat-aside">
        <section class="panel sidebar-box"><h2>常用场景</h2><div class="quick-list">
          <button v-for="example in examples" :key="example.title" class="quick-action" type="button" :disabled="!!pending" @click="prefill(example.text)"><component :is="example.icon" :size="18" /> <span>{{ example.title }}</span></button>
        </div></section>
        <section class="panel sidebar-box"><h2><Wrench :size="17" /> 工具执行</h2>
          <p v-if="!tools.length" class="muted">请求调用工具时，进度将在此显示。</p>
          <ol v-else class="tools" aria-live="polite"><li v-for="tool in tools" :key="tool.id">
            <Clock3 v-if="tool.status === 'running'" :size="16" /><CheckCircle2 v-else-if="['ok', 'success', 'completed'].includes(tool.status)" :size="16" class="in-stock" /><CircleAlert v-else :size="16" />
            <div><strong>{{ toolLabels[tool.name] || tool.name }}</strong><small>{{ tool.status === 'running' ? '执行中' : tool.status === 'stopped' ? '已停止跟踪' : ['ok', 'success', 'completed'].includes(tool.status) ? '已完成' : '处理异常' }}<template v-if="tool.durationMs !== undefined"> · {{ Math.round(tool.durationMs) }} ms</template></small></div>
          </li></ol>
        </section>
      </aside>
    </div>
    <ProductDetails v-model="selected" @ask="prefill" />
  </section>
</template>
