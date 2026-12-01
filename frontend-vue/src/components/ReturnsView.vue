<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { LifeBuoy, Sparkles } from '@lucide/vue'
import { api, errorText, requestBody } from '../api'
import { useAuth } from '../auth'
import { dateTime, statusName } from '../format'
import type { ReturnRequest } from '../types'

defineEmits<{ ask: [message: string] }>()
const auth = useAuth()
const returns = ref<ReturnRequest[]>([])
const selected = ref<ReturnRequest | null>(null)
const detailsOpen = ref(false)
const loading = ref(false)
const detailsLoading = ref(false)
const saving = ref(false)
const error = ref('')
const detailError = ref('')
const note = ref('')
const status = ref('')
const controller = new AbortController()
let detailRequest: AbortController | null = null
const next: Record<string, string[]> = { REQUESTED: ['APPROVED', 'REJECTED'], APPROVED: ['RECEIVED'], RECEIVED: ['REFUNDED'] }
const available = computed(() => selected.value ? next[selected.value.status] ?? [] : [])

async function load() {
  loading.value = true
  error.value = ''
  try { returns.value = await api<ReturnRequest[]>('/returns', auth.token, { signal: controller.signal }) }
  catch (problem) { if (!controller.signal.aborted) error.value = errorText(problem) }
  finally { loading.value = false }
}

async function showDetails(row: ReturnRequest) {
  detailRequest?.abort()
  const request = new AbortController()
  detailRequest = request
  selected.value = row
  detailError.value = ''
  status.value = ''
  note.value = ''
  detailsLoading.value = true
  detailsOpen.value = true
  try { selected.value = await api<ReturnRequest>(`/returns/${encodeURIComponent(row.id)}`, auth.token, { signal: request.signal }) }
  catch (problem) { if (!request.signal.aborted) detailError.value = errorText(problem) }
  finally { if (detailRequest === request) detailsLoading.value = false }
}

async function update() {
  if (!selected.value || !available.value.includes(status.value)) return
  saving.value = true
  detailError.value = ''
  const row = selected.value
  try {
    const merged = await api<ReturnRequest>(`/returns/${encodeURIComponent(row.id)}`, auth.token, requestBody('PATCH', { status: status.value, note: note.value.trim() }))
    await Promise.all([showDetails(merged), load()])
  } catch (problem) { detailError.value = errorText(problem) }
  finally { saving.value = false }
}

onMounted(load)
onUnmounted(() => { controller.abort(); detailRequest?.abort() })
</script>

<template>
  <section aria-labelledby="returns-heading">
    <header class="section-heading page-heading"><div><h1 id="returns-heading">售后管理</h1><p>{{ auth.isStaff ? '审核退货申请并更新处理进度。' : '查看退货申请和处理进度。' }}</p></div><button v-if="!auth.isStaff" class="button primary" type="button" @click="$emit('ask', '我想申请退货。')"><Sparkles :size="17" /> 申请退货</button></header>
    <p v-if="loading" class="subtle-state" role="status">正在加载售后申请…</p>
    <div v-else-if="error" class="empty panel"><p class="error" role="alert">{{ error }}</p><button class="button secondary" @click="load">重新加载</button></div>
    <div v-else-if="!returns.length" class="empty panel"><LifeBuoy :size="30" /><h2>暂无售后申请</h2><button v-if="!auth.isStaff" class="button secondary" type="button" @click="$emit('ask', '')">咨询 AI 客服</button></div>
    <div v-else class="record-list">
      <article v-for="row in returns" :key="row.id" class="panel record-card">
        <header class="record-header"><div><h2>申请 {{ row.id }}</h2><small>订单 {{ row.orderId }} · {{ dateTime(row.createdAt) }}</small></div><span class="status">{{ statusName(row.status) }}</span></header>
        <p class="record-description">{{ row.reason }}</p>
        <div class="record-footer"><button class="button secondary" type="button" @click="showDetails(row)">查看进度</button></div>
      </article>
    </div>
  </section>
  <ElDialog v-model="detailsOpen" width="min(580px, 94vw)" :title="`售后申请 ${selected?.id ?? ''}`" :close-on-click-modal="!saving" @close="detailRequest?.abort()">
    <template v-if="selected">
      <div class="record-header"><div><strong>订单 {{ selected.orderId }}</strong><small>{{ selected.orderItemId }}</small></div><span class="status">{{ statusName(selected.status) }}</span></div>
      <p class="record-description">{{ selected.reason }}</p>
      <p v-if="detailsLoading" class="subtle-state" role="status">正在加载处理记录…</p>
      <ol v-else-if="selected.history?.length" class="timeline"><li v-for="(event, index) in selected.history" :key="index"><strong>{{ statusName(event.status) }}</strong><p v-if="event.note">{{ event.note }}</p><time :datetime="event.createdAt">{{ dateTime(event.createdAt) }}</time></li></ol>
      <p v-if="detailError" class="error" role="alert">{{ detailError }}</p>
      <form v-if="auth.isStaff && available.length && !detailsLoading" class="dialog-form" @submit.prevent="update">
        <label>处理结果<select v-model="status" required><option disabled value="">选择下一状态</option><option v-for="value in available" :key="value" :value="value">{{ statusName(value) }}</option></select></label>
        <label>处理备注<textarea v-model="note" rows="3" maxlength="500"></textarea></label>
        <button class="button primary" type="submit" :disabled="saving">保存处理结果</button>
      </form>
    </template>
  </ElDialog>
</template>
