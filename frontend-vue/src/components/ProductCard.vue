<script setup lang="ts">
import { categoryNames, featureName, money } from '../format'
import type { Product } from '../types'

defineProps<{ product: Product; compact?: boolean }>()
defineEmits<{ open: [product: Product] }>()
</script>

<template>
  <article class="product-card" :class="{ compact }">
    <button class="product-image" type="button" :aria-label="`查看 ${product.name}`" @click="$emit('open', product)">
      <span :class="['category-art', `art-${product.category}`]" aria-hidden="true"></span>
      <span class="category-pill">{{ categoryNames[product.category] || product.category }}</span>
    </button>
    <div class="product-info">
      <p class="product-brand">{{ product.brand }}</p>
      <button class="product-name" type="button" @click="$emit('open', product)">{{ product.name }}</button>
      <div v-if="product.features?.length" class="tag-row">
        <span v-for="feature in product.features.slice(0, 2)" :key="feature" class="tag">{{ featureName(feature) }}</span>
      </div>
      <div class="price-line"><strong>{{ money(product.price) }}</strong><small :class="product.stock > 0 ? 'in-stock' : 'out-stock'">{{ product.stock > 0 ? `库存 ${product.stock}` : '暂时缺货' }}</small></div>
    </div>
  </article>
</template>
