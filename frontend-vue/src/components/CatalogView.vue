<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { BatteryCharging, Grip, Headphones, Keyboard, Mouse, Search, Sparkles } from '@lucide/vue'
import { api, errorText } from '../api'
import { useAuth } from '../auth'
import { categoryNames } from '../format'
import type { Product } from '../types'
import ProductCard from './ProductCard.vue'
import ProductDetails from './ProductDetails.vue'

defineEmits<{ ask: [message: string] }>()
const auth = useAuth()

const categories = [{ id: '', icon: Grip }, { id: 'headphones', icon: Headphones }, { id: 'keyboard', icon: Keyboard }, { id: 'mouse', icon: Mouse }, { id: 'powerbank', icon: BatteryCharging }]
const products = ref<Product[]>([])
const selected = ref<Product | null>(null)
const category = ref('')
const query = ref('')
const maxPrice = ref<number | ''>('')
const loading = ref(false)
const error = ref('')
const page = ref(1)
const perPage = 8
const pageCount = computed(() => Math.ceil(products.value.length / perPage))
const shown = computed(() => products.value.slice((page.value - 1) * perPage, page.value * perPage))
let activeRequest: AbortController | null = null

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  const search = new URLSearchParams()
  if (category.value) search.set('category', category.value)
  if (query.value.trim()) search.set('q', query.value.trim())
  if (maxPrice.value !== '') search.set('maxPrice', String(maxPrice.value))
  loading.value = true
  error.value = ''
  try {
    products.value = await api<Product[]>(`/products?${search}`, null, { signal: request.signal })
    page.value = 1
  } catch (problem) {
    if (!request.signal.aborted) error.value = errorText(problem)
  } finally {
    if (activeRequest === request) loading.value = false
  }
}

function selectCategory(value: string) {
  category.value = value
  void load()
}

function pagination(next: number) {
  page.value = next
  document.getElementById('catalog-heading')?.scrollIntoView({ block: 'start' })
}

onMounted(load)
onUnmounted(() => activeRequest?.abort())
</script>

<template>
  <section class="hero" aria-labelledby="hero-title">
    <div class="hero-copy">
      <h1 id="hero-title">数码好物，<br />挑起来更简单。</h1>
      <p>浏览耳机、键鼠与移动电源。<br v-if="!auth.isStaff" /><template v-if="!auth.isStaff">选购建议、物流进度和售后问题，随时问 AI 客服。</template></p>
      <button v-if="!auth.isStaff" class="button hero-button" type="button" @click="$emit('ask', '')"><Sparkles :size="18" /> 咨询 AI 客服</button>
    </div>
  </section>

  <section class="catalog-section" aria-labelledby="catalog-heading">
    <div class="section-heading catalog-heading">
      <div><h2 id="catalog-heading">商品商城</h2><p>按品类浏览，或查找指定商品和实时库存。</p></div>
      <form class="search-form" role="search" @submit.prevent="load">
        <label class="search-field"><Search :size="17" aria-hidden="true" /><input v-model="query" type="search" placeholder="搜索商品、品牌或 SKU" aria-label="搜索商品、品牌或 SKU" /></label>
        <input v-model.number="maxPrice" class="budget-field" type="number" min="0" step="0.01" placeholder="最高价" aria-label="最高价格（元）" />
        <button class="button secondary" type="submit">搜索</button>
      </form>
    </div>
    <div class="catalog-controls">
      <div class="category-controls" aria-label="商品品类">
        <button v-for="item in categories" :key="item.id" class="filter" :class="{ selected: category === item.id }" :aria-pressed="category === item.id" type="button" @click="selectCategory(item.id)">
          <component :is="item.icon" :size="18" /> {{ categoryNames[item.id] || '全部商品' }}
        </button>
      </div>
      <span v-if="!loading && !error" class="results-count">{{ products.length }} 件商品</span>
    </div>
    <p v-if="loading" class="subtle-state" role="status">正在加载商品…</p>
    <div v-else-if="error" class="panel empty"><p class="error" role="alert">{{ error }}</p><button class="button secondary" type="button" @click="load">重新加载</button></div>
    <div v-else-if="!shown.length" class="panel empty"><p>没有找到符合条件的商品。</p><button class="button secondary" type="button" @click="query = ''; maxPrice = ''; selectCategory('')">清空筛选</button></div>
    <div v-else class="product-grid"><ProductCard v-for="product in shown" :key="product.sku" :product="product" @open="selected = $event" /></div>
    <nav v-if="pageCount > 1 && !loading && !error" class="pagination" aria-label="商品分页">
      <button class="button secondary" type="button" :disabled="page <= 1" @click="pagination(page - 1)">上一页</button>
      <span>{{ page }} / {{ pageCount }}</span>
      <button class="button secondary" type="button" :disabled="page >= pageCount" @click="pagination(page + 1)">下一页</button>
    </nav>
  </section>
  <ProductDetails v-model="selected" :allow-ask="!auth.isStaff" @ask="$emit('ask', $event)" />
</template>
