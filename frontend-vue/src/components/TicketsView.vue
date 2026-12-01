<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { Bot, CircleUserRound, Headphones, Send, Sparkles } from '@lucide/vue'
import { api, errorText, requestBody } from '../api'
import { useAuth } from '../auth'
import { dateTime, statusName } from '../format'
import type { Ticket } from '../types'

defineEmits<{ ask: [message: string] }>()
const auth = useAuth()
const rows = ref<Ticket[]>([])
const selected = ref<Ticket | null>(null)
const filter = ref('')
const loading = ref(false)
const detailLoading = ref(false)
const saving = ref(false)
const loadError = ref('')
const detailError = ref('')
const reply = ref('')
const suggestion = ref('')
const summary = ref('')
const status = ref('')
const controller = new AbortController()
let detailRequest: AbortController | null = null
const next: Record<string, string[]> = { OPEN: ['IN_PROGRESS'], IN_PROGRESS: ['RESOLVED'], RESOLVED: ['CLOSED', 'IN_PROGRESS'] }
const statuses = computed(() => selected.value ? next[selected.value.status] ?? [] : [])
const filtered = computed(() => filter.value ? rows.value.filter((row) => row.status === filter.value) : rows.value)

async function load() {
  loading.value = true
  loadError.value = ''
  try { rows.value = await api<Ticket[]>('/tickets', auth.token, { signal: controller.signal }) }
  catch (problem) { if (!controller.signal.aborted) loadError.value = errorText(problem) }
  finally { loading.value = false }
}

async function showTicket(id: Ticket['id'], clearReply = true) {
  detailRequest?.abort()
  const request = new AbortController()
  detailRequest = request
  detailLoading.value = true
  detailError.value = ''
  if (clearReply) reply.value = ''
  try {
    selected.value = await api<Ticket>(`/tickets/${encodeURIComponent(id)}`, auth.token, { signal: request.signal })
    suggestion.value = selected.value.suggestedReply ?? ''
    summary.value = selected.value.summary ?? ''
    status.value = ''
  } catch (problem) { if (!request.signal.aborted) detailError.value = errorText(problem) }
  finally { if (detailRequest === request) detailLoading.value = false }
}

async function update(method: 'PATCH' | 'POST', suffix: string, data: object) {
  if (!selected.value || saving.value) return
  const id = selected.value.id
  saving.value = true
  detailError.value = ''
  try {
    await api(`/tickets/${encodeURIComponent(id)}${suffix}`, auth.token, requestBody(method, data))
    await Promise.all([showTicket(id, method === 'POST'), load()])
  } catch (problem) { detailError.value = errorText(problem) }
  finally { saving.value = false }
}

function replyToTicket() {
  if (reply.value.trim()) void update('POST', '/messages', { message: reply.value.trim() })
}

onMounted(load)
onUnmounted(() => { controller.abort(); detailRequest?.abort() })
</script>

<template>
  <section aria-labelledby="tickets-heading">
    <header class="section-heading page-heading"><div><h1 id="tickets-heading">{{ auth.isStaff ? '工单工作台' : '服务工单' }}</h1><p>{{ auth.isStaff ? '查看 AI 摘要、接管请求并回复顾客。' : '查看客服回复与问题处理进度。' }}</p></div><button v-if="!auth.isStaff" class="button primary" type="button" @click="$emit('ask', '我想联系人工客服。')"><Headphones :size="18" /> 联系客服</button></header>
    <div class="workspace-layout">
      <section class="panel workspace-list" aria-label="工单列表">
        <header class="workspace-list-heading"><h2>工单列表</h2><select v-model="filter" aria-label="筛选工单状态"><option value="">全部状态</option><option v-for="value in ['OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED']" :key="value" :value="value">{{ statusName(value) }}</option></select></header>
        <p v-if="loading" class="subtle-state" role="status">正在加载工单…</p>
        <div v-else-if="loadError" class="empty"><p class="error" role="alert">{{ loadError }}</p><button class="button secondary" @click="load">重新加载</button></div>
        <p v-else-if="!filtered.length" class="subtle-state">当前没有符合条件的工单。</p>
        <ul v-else class="ticket-list"><li v-for="ticket in filtered" :key="ticket.id"><button class="ticket-row" :class="{ selected: selected?.id === ticket.id }" :aria-pressed="selected?.id === ticket.id" type="button" :disabled="saving" @click="showTicket(ticket.id)">
          <div><strong>{{ ticket.subject }}</strong><span class="status">{{ statusName(ticket.status) }}</span></div><small>{{ ticket.id }} · {{ dateTime(ticket.createdAt) }}</small>
        </button></li></ul>
      </section>
      <section class="panel workspace-detail" aria-label="工单详情">
        <p v-if="detailLoading" class="subtle-state" role="status">正在读取工单…</p>
        <template v-else-if="selected">
          <header class="record-header"><div><h2>{{ selected.subject }}</h2><small>{{ selected.id }}<template v-if="selected.orderId"> · 订单 {{ selected.orderId }}</template></small></div><span class="status">{{ statusName(selected.status) }}</span></header>
          <div class="tag-row"><span class="tag">{{ statusName(selected.category) }}</span><span class="tag" :class="{ warning: ['URGENT', 'HIGH'].includes(selected.priority) }">{{ statusName(selected.priority) }}</span></div>
          <p class="record-description">{{ selected.description }}</p>
          <template v-if="auth.isStaff">
            <div class="actions ticket-controls">
              <button v-if="!selected.assigneeId && selected.status === 'OPEN'" class="button primary" type="button" :disabled="saving" @click="update('PATCH', '', { takeOver: true })"><Headphones :size="17" /> 接管工单</button>
              <span v-else-if="selected.assigneeId" class="muted">已指派客服 {{ selected.assigneeId }}</span>
              <form v-if="statuses.length" class="actions inline-form" @submit.prevent="update('PATCH', '', { status })"><select v-model="status" aria-label="工单的下一状态" required><option value="" disabled>更新状态</option><option v-for="value in statuses" :key="value" :value="value">{{ statusName(value) }}</option></select><button class="button secondary" :disabled="saving" type="submit">保存状态</button></form>
            </div>
            <section class="ticket-ai"><h3><Sparkles :size="18" /> AI 辅助处理</h3><form class="dialog-form" @submit.prevent="update('PATCH', '', { summary: summary.trim(), suggestedReply: suggestion.trim() })">
              <label>问题摘要<textarea v-model="summary" maxlength="1500" rows="3" required></textarea></label>
              <label>建议回复<textarea v-model="suggestion" maxlength="1500" rows="3"></textarea></label>
              <div class="actions"><button class="button secondary" :disabled="saving" type="submit">保存摘要和建议</button><button class="button secondary" :disabled="!suggestion.trim()" type="button" @click="reply = suggestion">填入回复</button></div>
            </form></section>
          </template>
          <section class="ticket-discussion"><h3>处理记录</h3><p v-if="!selected.messages?.length" class="muted">暂无回复。</p>
            <ul v-else class="message-list"><li v-for="entry in selected.messages" :key="entry.id"><CircleUserRound :size="21" /><div><strong>{{ entry.authorName }}</strong><time>{{ dateTime(entry.createdAt) }}</time><p>{{ entry.message }}</p></div></li></ul>
            <form v-if="selected.status !== 'CLOSED'" class="dialog-form" @submit.prevent="replyToTicket"><label>回复工单<textarea v-model="reply" maxlength="2000" rows="3" required></textarea></label><button class="button primary" :disabled="saving || !reply.trim()" type="submit"><Send :size="17" /> 发送回复</button></form>
          </section>
        </template>
        <div v-else class="empty"><div class="feature-icon"><Bot :size="24" /></div><h2>选择一个工单</h2><p>在列表中选择工单以查看详细信息。</p></div>
        <p v-if="detailError" class="error" role="alert">{{ detailError }}</p>
      </section>
    </div>
  </section>
</template>
