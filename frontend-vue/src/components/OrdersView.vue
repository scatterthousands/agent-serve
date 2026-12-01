<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { Package, Sparkles, Truck } from '@lucide/vue'
import { api, errorText } from '../api'
import { useAuth } from '../auth'
import { dateTime, money, statusName } from '../format'
import type { Logistics, Order } from '../types'

defineEmits<{ ask: [message: string] }>()
const auth = useAuth()
const orders = ref<Order[]>([])
const loading = ref(false)
const error = ref('')
const logistics = ref<Logistics | null>(null)
const logisticsOpen = ref(false)
const logisticsLoading = ref(false)
const logisticsError = ref('')
const selectedOrder = ref('')
const ordersRequest = new AbortController()
let logisticsRequest: AbortController | null = null

async function load() {
  loading.value = true
  error.value = ''
  try { orders.value = await api<Order[]>('/orders', auth.token, { signal: ordersRequest.signal }) }
  catch (problem) { if (!ordersRequest.signal.aborted) error.value = errorText(problem) }
  finally { loading.value = false }
}

async function track(order: Order) {
  logisticsRequest?.abort()
  const controller = new AbortController()
  logisticsRequest = controller
  selectedOrder.value = order.id
  logistics.value = null
  logisticsError.value = ''
  logisticsLoading.value = true
  logisticsOpen.value = true
  try { logistics.value = await api<Logistics>(`/orders/${encodeURIComponent(order.id)}/logistics`, auth.token, { signal: controller.signal }) }
  catch (problem) { if (!controller.signal.aborted) logisticsError.value = errorText(problem) }
  finally { if (logisticsRequest === controller) logisticsLoading.value = false }
}

onMounted(load)
onUnmounted(() => { ordersRequest.abort(); logisticsRequest?.abort() })
</script>

<template>
  <section aria-labelledby="orders-heading">
    <header class="section-heading page-heading"><div><h1 id="orders-heading">{{ auth.isStaff ? '订单列表' : '我的订单' }}</h1><p>{{ auth.isStaff ? '查看顾客订单与物流进度。' : '查看购买记录、物流轨迹和售后入口。' }}</p></div></header>
    <p v-if="loading" class="subtle-state" role="status">正在加载订单…</p>
    <div v-else-if="error" class="empty panel"><p class="error" role="alert">{{ error }}</p><button class="button secondary" @click="load">重新加载</button></div>
    <div v-else-if="!orders.length" class="empty panel"><Package :size="30" /><h2>暂无订单</h2><a class="button secondary" href="#catalog">浏览商品</a></div>
    <div v-else class="record-list">
      <article v-for="order in orders" :key="order.id" class="panel record-card">
        <header class="record-header"><div><h2>{{ order.id }}</h2><small>{{ dateTime(order.createdAt) }}</small></div><span class="status">{{ statusName(order.status) }}</span></header>
        <ul class="line-items"><li v-for="item in order.items" :key="item.id"><div class="item-icon"><Package :size="21" /></div><div><strong>{{ item.name }}</strong><small>{{ item.sku }} · 数量 {{ item.quantity }}</small></div><strong>{{ money(item.price) }}</strong></li></ul>
        <div class="record-footer"><span v-if="order.deliveredAt" class="muted">签收于 {{ dateTime(order.deliveredAt) }}</span><div class="actions">
          <button class="button secondary" type="button" @click="track(order)"><Truck :size="17" /> 查看物流</button>
          <button v-if="!auth.isStaff" class="button secondary" type="button" @click="$emit('ask', `我想咨询订单 ${order.id} 的售后。`)"><Sparkles :size="16" /> 咨询售后</button>
        </div></div>
      </article>
    </div>
  </section>
  <ElDialog v-model="logisticsOpen" width="min(570px, 94vw)" :title="`${selectedOrder} 的物流`" @close="logisticsRequest?.abort()">
    <p v-if="logisticsLoading" class="subtle-state" role="status">正在查询物流…</p>
    <p v-else-if="logisticsError" class="error" role="alert">{{ logisticsError }}</p>
    <template v-else-if="logistics">
      <div class="record-header"><div><strong>{{ logistics.carrier }}</strong><small>{{ logistics.trackingNumber }}</small></div><span class="status" :class="{ warning: ['EXCEPTION', 'DELAYED'].includes(logistics.status) }">{{ statusName(logistics.status) }}</span></div>
      <ol class="timeline"><li v-for="(event, index) in logistics.events" :key="`${event.at}-${index}`"><strong>{{ event.description }}</strong><time :datetime="event.at">{{ dateTime(event.at) }}</time></li></ol>
    </template>
  </ElDialog>
</template>
