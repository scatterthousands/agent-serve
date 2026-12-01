<script setup lang="ts">
import { computed } from 'vue'
import { ElDialog } from 'element-plus'
import { Sparkles } from '@lucide/vue'
import { categoryNames, featureName, money } from '../format'
import type { Product } from '../types'

const product = defineModel<Product | null>({ required: true })
withDefaults(defineProps<{ allowAsk?: boolean }>(), { allowAsk: true })
defineEmits<{ ask: [message: string] }>()
const visible = computed({ get: () => !!product.value, set: (open) => { if (!open) product.value = null } })
</script>

<template>
  <ElDialog v-model="visible" width="min(560px, 94vw)" :title="product?.name || '商品详情'">
    <div v-if="product" class="detail-product">
      <div class="product-image large"><span :class="['category-art', `art-${product.category}`]" aria-hidden="true"></span><span class="category-pill">品类示意图</span></div>
      <div class="detail-meta"><span>{{ product.brand }} · {{ product.sku }} · {{ categoryNames[product.category] || product.category }}</span><strong>{{ money(product.price) }}</strong></div>
      <p>{{ product.description }}</p>
      <div class="tag-row"><span v-for="feature in product.features" :key="feature" class="tag">{{ featureName(feature) }}</span></div>
      <div v-if="product.scenarios?.length" class="detail-meta"><span>使用场景</span><span>{{ product.scenarios.join('、') }}</span></div>
      <div class="detail-meta"><span>可售库存</span><strong>{{ product.stock }}</strong></div>
      <button v-if="allowAsk" class="button primary" type="button" @click="$emit('ask', `我想了解 ${product.name}（${product.sku}）。`); visible = false"><Sparkles :size="17" /> 咨询这款商品</button>
    </div>
  </ElDialog>
</template>
