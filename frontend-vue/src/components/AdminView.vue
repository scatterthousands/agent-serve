<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Boxes, ClipboardList, Plus, ShieldCheck, Users } from '@lucide/vue'
import { api, errorText, requestBody } from '../api'
import { useAuth } from '../auth'
import { categoryNames, money, statusName } from '../format'
import type { Product } from '../types'

interface Policy { windowDays: number; description: string }
interface Staff { id: string | number; name: string; email: string; role: string; active: boolean }
const auth = useAuth()
const tab = ref<'products' | 'fulfillment' | 'policy' | 'staff'>('products')
const tabs = [{ id: 'products', name: '商品与库存', icon: Boxes }, { id: 'fulfillment', name: '订单与物流', icon: ClipboardList }, { id: 'policy', name: '售后政策', icon: ShieldCheck }, { id: 'staff', name: '客服账号', icon: Users }] as const
const products = ref<Product[]>([])
const staff = ref<Staff[]>([])
const policy = ref<Policy | null>(null)
const selected = ref<Product | null>(null)
const search = ref('')
const productEditor = ref(false)
const newSku = ref(false)
const productForm = ref(emptyProduct())
const skuForm = ref(emptySku())
const order = ref({ id: '', status: '', trackingNumber: '', carrier: '', logisticsStatus: '', description: '' })
const staffForm = ref({ email: '', name: '', password: '' })
const busy = ref(false)
const error = ref('')
const notice = ref('')

function emptyProduct() { return { name: '', brand: '', category: 'headphones', description: '', features: '', scenarios: '', active: true } }
function emptySku() { return { sku: '', price: 0, stock: 0, active: true } }
function splitTags(value: string) { return value.split(/[,，、]/).map((tag) => tag.trim()).filter(Boolean) }

function edit(item?: Product) {
  selected.value = item ?? null
  productEditor.value = true
  newSku.value = false
  productForm.value = item ? { ...item, active: item.productActive ?? item.active, features: item.features.join('、'), scenarios: item.scenarios.join('、') } : emptyProduct()
  skuForm.value = item ? { sku: item.sku, price: item.price, stock: item.stock, active: item.skuActive ?? item.active } : emptySku()
  error.value = ''
  notice.value = ''
}

async function task(work: () => Promise<void>, success = '') {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try { await work(); notice.value = success }
  catch (problem) { error.value = errorText(problem) }
  finally { busy.value = false }
}

async function reload() {
  if (tab.value === 'products') products.value = await api<Product[]>('/admin/products', auth.token)
  if (tab.value === 'policy') policy.value = await api<Policy>('/admin/policy', auth.token)
  if (tab.value === 'staff') staff.value = await api<Staff[]>('/admin/staff', auth.token)
}

function selectTab(value: typeof tab.value) {
  tab.value = value
  productEditor.value = false
  void task(reload)
}

function saveProduct() {
  const editItem = selected.value
  const { name, brand, category, description, features, scenarios, active } = productForm.value
  const product = { name, brand, category, description, features: splitTags(features), scenarios: splitTags(scenarios), active }
  void task(async () => {
    if (editItem) await api(`/admin/products/${encodeURIComponent(editItem.id)}`, auth.token, requestBody('PUT', product))
    else await api('/admin/products', auth.token, requestBody('POST', { product, sku: skuForm.value }))
    productEditor.value = false
    await reload()
  }, '商品已保存。')
}

function saveSku() {
  const item = selected.value
  if (!item) return
  void task(async () => {
    if (newSku.value) await api(`/admin/products/${encodeURIComponent(item.id)}/skus`, auth.token, requestBody('POST', skuForm.value))
    else await api(`/admin/skus/${encodeURIComponent(item.sku)}`, auth.token, requestBody('PUT', skuForm.value))
    productEditor.value = false
    await reload()
  }, 'SKU 已保存。')
}

function saveOrder(includeLogistics: boolean) {
  const { id, status, trackingNumber, carrier, logisticsStatus, description } = order.value
  const path = `/admin/orders/${encodeURIComponent(id.trim())}`
  void task(async () => {
    if (includeLogistics) await api(`${path}/logistics`, auth.token, requestBody('PUT', { trackingNumber, carrier, status: logisticsStatus, description }))
    else await api(path, auth.token, requestBody('PUT', { status }))
  }, includeLogistics ? '物流进度已保存。' : '订单状态已保存。')
}

function savePolicy() {
  if (!policy.value) return
  const { windowDays, description } = policy.value
  void task(async () => { policy.value = await api<Policy>('/admin/policy', auth.token, requestBody('PUT', { windowDays, description })) }, '售后政策已保存。')
}

function createStaff() {
  void task(async () => {
    await api('/admin/staff', auth.token, requestBody('POST', staffForm.value))
    staffForm.value = { email: '', name: '', password: '' }
    await reload()
  }, '客服账号已创建。')
}

function toggleStaff(member: Staff) {
  void task(async () => {
    await api('/admin/staff', auth.token, requestBody('PATCH', { id: member.id, active: !member.active }))
    await reload()
  }, '客服账号状态已更新。')
}

onMounted(() => task(reload))
</script>

<template>
  <section aria-labelledby="admin-heading">
    <header class="section-heading page-heading"><div><h1 id="admin-heading">商城管理</h1><p>管理商品目录、履约进度、售后政策和客服账号。</p></div></header>
    <div class="category-controls" aria-label="管理模块"><button v-for="item in tabs" :key="item.id" type="button" class="filter" :class="{ selected: tab === item.id }" :aria-pressed="tab === item.id" :disabled="busy" @click="selectTab(item.id)"><component :is="item.icon" :size="17" /> {{ item.name }}</button></div>
    <p v-if="error" class="error admin-feedback" role="alert">{{ error }}</p>
    <p v-if="notice" class="success admin-feedback" role="status">{{ notice }}</p>
    <div v-if="tab === 'products'" class="panel admin-panel">
      <header class="workspace-list-heading"><h2>商品与库存</h2><div class="actions"><input v-model="search" type="search" placeholder="搜索名称或 SKU" aria-label="筛选管理商品" /><button class="button primary" type="button" :disabled="busy" @click="edit()"><Plus :size="16" /> 新建商品</button></div></header>
      <div v-if="productEditor" class="admin-editor">
        <header class="workspace-list-heading"><h3>{{ selected ? `编辑 ${selected.name}` : '新建商品' }}</h3><button class="button secondary" type="button" :disabled="busy" @click="productEditor = false">关闭</button></header>
        <div class="admin-grid">
          <form id="product-edit" class="dialog-form" @submit.prevent="saveProduct">
            <label>商品名称<input v-model="productForm.name" required maxlength="120" /></label><label>品牌<input v-model="productForm.brand" required maxlength="80" /></label>
            <label>品类<select v-model="productForm.category"><option v-for="(label, value) in categoryNames" :key="value" :value="value">{{ label }}</option></select></label>
            <label>描述<textarea v-model="productForm.description" rows="3" maxlength="1200"></textarea></label>
            <label>功能标签（用逗号分隔）<input v-model="productForm.features" /></label><label>使用场景（用逗号分隔）<input v-model="productForm.scenarios" /></label>
            <label class="check-label"><input v-model="productForm.active" type="checkbox" /> 商品上架</label>
            <button class="button primary" type="submit" :disabled="busy">保存商品</button>
          </form>
          <form class="dialog-form" @submit.prevent="saveSku">
            <h3>{{ selected ? (newSku ? '新增 SKU' : '价格与库存') : '首个 SKU' }}</h3>
            <label>SKU 编码<input v-model="skuForm.sku" :disabled="!!selected && !newSku" :form="selected ? undefined : 'product-edit'" required maxlength="60" pattern="[A-Za-z0-9._\-]+" /></label>
            <label>价格（元）<input v-model.number="skuForm.price" type="number" min="0" step="0.01" :form="selected ? undefined : 'product-edit'" required /></label>
            <label>库存<input v-model.number="skuForm.stock" type="number" min="0" step="1" :form="selected ? undefined : 'product-edit'" required /></label>
            <label class="check-label"><input v-model="skuForm.active" type="checkbox" /> SKU 可售</label>
            <div v-if="selected" class="actions"><button type="submit" class="button primary" :disabled="busy">保存 SKU</button><button v-if="!newSku" type="button" class="button secondary" :disabled="busy" @click="newSku = true; skuForm = emptySku()">新增 SKU</button></div>
          </form>
        </div>
      </div>
      <p v-if="busy && !products.length" class="subtle-state" role="status">正在加载商品…</p>
      <div v-else class="table-scroll"><table><thead><tr><th>商品 / SKU</th><th>价格</th><th>库存</th><th>状态</th><th>操作</th></tr></thead><tbody>
        <tr v-for="item in products.filter((product) => `${product.name} ${product.sku}`.toLowerCase().includes(search.trim().toLowerCase()))" :key="item.sku"><td><strong>{{ item.name }}</strong><small>{{ item.sku }}</small></td><td>{{ money(item.price) }}</td><td>{{ item.stock }}</td><td>{{ item.active ? '在售' : '已下架' }}</td><td><button type="button" class="button secondary" :disabled="busy" @click="edit(item)">编辑</button></td></tr>
      </tbody></table></div>
    </div>
    <div v-else-if="tab === 'fulfillment'" class="panel admin-panel admin-grid">
      <form class="dialog-form" @submit.prevent="saveOrder(false)"><h2>订单状态</h2><label>订单编号<input v-model="order.id" placeholder="ORD-1001" required /></label><label>新状态<select v-model="order.status" required><option value="" disabled>选择状态</option><option v-for="value in ['PAID', 'SHIPPED', 'DELIVERED', 'CANCELLED']" :key="value" :value="value">{{ statusName(value) }}</option></select></label><button class="button primary" :disabled="busy" type="submit">更新订单</button></form>
      <form class="dialog-form" @submit.prevent="saveOrder(true)"><h2>物流进度</h2><label>订单编号<input v-model="order.id" placeholder="ORD-1001" required /></label><label>物流单号<input v-model="order.trackingNumber" required /></label><label>承运商<input v-model="order.carrier" required /></label><label>物流状态<select v-model="order.logisticsStatus" required><option value="" disabled>选择状态</option><option v-for="value in ['IN_TRANSIT', 'DELAYED', 'EXCEPTION', 'DELIVERED']" :key="value" :value="value">{{ statusName(value) }}</option></select></label><label>轨迹描述<textarea v-model="order.description" rows="3" required></textarea></label><button class="button primary" type="submit" :disabled="busy">保存物流</button></form>
    </div>
    <div v-else-if="tab === 'policy'" class="panel admin-panel">
      <h2>售后政策</h2><p v-if="busy && !policy" class="subtle-state">正在读取政策…</p>
      <form v-if="policy" class="dialog-form admin-editor" @submit.prevent="savePolicy"><label>签收后可申请退货天数<input v-model.number="policy.windowDays" type="number" min="1" max="365" required /></label><label>政策说明<textarea v-model="policy.description" rows="5" required maxlength="1500"></textarea></label><button class="button primary" type="submit" :disabled="busy">保存政策</button></form>
    </div>
    <div v-else class="panel admin-panel admin-grid">
      <form class="dialog-form" @submit.prevent="createStaff"><h2>新建客服账号</h2><label>姓名<input v-model="staffForm.name" required maxlength="80" /></label><label>客服邮箱<input v-model="staffForm.email" type="email" required maxlength="254" /></label><label>初始密码<input v-model="staffForm.password" type="password" autocomplete="new-password" minlength="12" maxlength="72" required /></label><button class="button primary" type="submit" :disabled="busy">创建账号</button></form>
      <section><h2>客服人员</h2><p v-if="busy && !staff.length" class="subtle-state">正在读取账号…</p><ul v-else class="staff-list"><li v-for="member in staff" :key="member.id"><div><strong>{{ member.name }}</strong><small>{{ member.email }}</small></div><button class="button secondary" type="button" :disabled="busy" @click="toggleStaff(member)">{{ member.active ? '停用' : '启用' }}</button></li></ul></section>
    </div>
  </section>
</template>
