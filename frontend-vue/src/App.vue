<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import { Bot, Boxes, Headphones, LifeBuoy, LogIn, LogOut, Package, ShoppingBag, Sparkles, TicketCheck } from '@lucide/vue'
import { errorText } from './api'
import { useAuth } from './auth'
import CatalogView from './components/CatalogView.vue'
import ChatView from './components/ChatView.vue'
import OrdersView from './components/OrdersView.vue'
import ReturnsView from './components/ReturnsView.vue'
import TicketsView from './components/TicketsView.vue'
import AdminView from './components/AdminView.vue'

const auth = useAuth()
const pages = ['catalog', 'orders', 'chat', 'returns', 'tickets', 'admin'] as const
type Page = typeof pages[number]
const nav = [
  { id: 'catalog', label: '商品商城', icon: ShoppingBag },
  { id: 'orders', label: '我的订单', icon: Package },
  { id: 'chat', label: 'AI 客服', icon: Sparkles },
  { id: 'returns', label: '售后管理', icon: LifeBuoy },
  { id: 'tickets', label: '服务工单', icon: TicketCheck },
] as const
const availableNav = computed(() => auth.isStaff ? nav.filter((item) => item.id !== 'chat') : nav)

function readPage(): Page {
  const value = location.hash.slice(1)
  return pages.find((page) => page === value) ?? 'catalog'
}

const page = ref<Page>(readPage())
const chatDraft = ref('')
const loginOpen = ref(false)
const loginEmail = ref('')
const loginPassword = ref('')
const loginError = ref('')
const loginBusy = ref(false)
const roleLabels = { CUSTOMER: '顾客', SUPPORT: '客服', ADMIN: '管理员' }

function syncPage() {
  page.value = readPage()
  window.scrollTo(0, 0)
}

function openLogin(message = '') {
  loginError.value = message
  loginOpen.value = true
}

function unauthorized() {
  auth.logout()
  chatDraft.value = ''
  openLogin('登录已失效，请重新登录。')
}

async function signIn() {
  loginBusy.value = true
  loginError.value = ''
  try {
    await auth.login(loginEmail.value.trim(), loginPassword.value)
    loginOpen.value = false
    loginPassword.value = ''
  } catch (error) {
    loginError.value = errorText(error)
  } finally {
    loginBusy.value = false
  }
}

function signOut() {
  auth.logout()
  chatDraft.value = ''
  location.hash = 'catalog'
}

function chatAbout(message = '') {
  if (auth.isStaff) {
    location.hash = 'tickets'
    return
  }
  chatDraft.value = message
  location.hash = 'chat'
  if (!auth.user) openLogin()
}

onMounted(() => {
  window.addEventListener('hashchange', syncPage)
  window.addEventListener('smartshop:unauthorized', unauthorized)
})

onUnmounted(() => {
  window.removeEventListener('hashchange', syncPage)
  window.removeEventListener('smartshop:unauthorized', unauthorized)
})
</script>

<template>
  <a class="skip-link" href="#main-content" @click.prevent="($refs.main as HTMLElement).focus()">跳到主要内容</a>
  <header class="site-header">
    <div class="shell header-inner">
      <a class="brand" href="#catalog" aria-label="SmartShop AI 首页">
        <span class="brand-mark"><ShoppingBag :size="20" :stroke-width="2.1" /></span>
        <span>SmartShop <b>AI</b></span>
      </a>
      <nav class="site-nav" aria-label="主导航">
        <a v-for="item in availableNav" :key="item.id" :href="`#${item.id}`" :aria-current="page === item.id ? 'page' : undefined">
          <component :is="item.icon" :size="17" aria-hidden="true" />
          {{ auth.isStaff && item.id === 'tickets' ? '工单工作台' : auth.isStaff && item.id === 'orders' ? '订单列表' : item.label }}
        </a>
        <a v-if="auth.user?.role === 'ADMIN'" href="#admin" :aria-current="page === 'admin' ? 'page' : undefined">
          <Boxes :size="17" aria-hidden="true" /> 商城管理
        </a>
      </nav>
      <div class="account">
        <template v-if="auth.user">
          <span class="account-name"><strong>{{ auth.user.name }}</strong><small>{{ roleLabels[auth.user.role] }}</small></span>
          <button class="icon-button" type="button" aria-label="退出登录" title="退出登录" @click="signOut"><LogOut :size="18" /></button>
        </template>
        <button v-else class="button secondary sign-in" type="button" @click="openLogin()"><LogIn :size="16" /> 登录</button>
      </div>
    </div>
  </header>

  <main id="main-content" ref="main" class="shell main-shell" tabindex="-1">
    <CatalogView v-if="page === 'catalog'" @ask="chatAbout" />
    <template v-else-if="!auth.user">
      <div class="empty panel lock-screen">
        <div class="feature-icon"><LogIn :size="25" /></div>
        <h1>登录后继续</h1>
        <p>登录即可查看订单、联系 AI 客服并跟进售后。</p>
        <button class="button primary" type="button" @click="openLogin()">登录账号</button>
      </div>
    </template>
    <template v-if="auth.user">
      <ChatView v-if="!auth.isStaff" v-show="page === 'chat'" v-model:draft="chatDraft" :active="page === 'chat'" :key="auth.user.id" />
      <div v-if="page === 'chat' && auth.isStaff" class="empty panel lock-screen"><h1>工单工作台</h1><p>通过工作台接管顾客的客服请求。</p><a class="button secondary" href="#tickets">查看工单</a></div>
      <OrdersView v-if="page === 'orders'" @ask="chatAbout" />
      <ReturnsView v-if="page === 'returns'" @ask="chatAbout" />
      <TicketsView v-if="page === 'tickets'" @ask="chatAbout" />
      <AdminView v-if="page === 'admin' && auth.user.role === 'ADMIN'" />
      <div v-if="page === 'admin' && auth.user.role !== 'ADMIN'" class="empty panel lock-screen">
        <h1>需要管理员权限</h1>
        <a class="button secondary" href="#catalog">回到商品商城</a>
      </div>
    </template>
  </main>

  <footer class="site-footer"><div class="shell footer-inner"><span>SmartShop AI</span><a :href="auth.isStaff ? '#tickets' : '#chat'"><Headphones :size="16" /> {{ auth.isStaff ? '工单工作台' : '联系客服' }}</a></div></footer>

  <ElDialog v-model="loginOpen" width="min(440px, 92vw)" title="登录 SmartShop" :close-on-click-modal="!loginBusy" destroy-on-close @closed="loginPassword = ''">
    <form class="dialog-form" @submit.prevent="signIn">
      <div class="feature-icon"><Bot :size="25" /></div>
      <label>邮箱<input v-model="loginEmail" type="email" name="email" autocomplete="username" placeholder="name@example.com" required /></label>
      <label>密码<input v-model="loginPassword" type="password" name="password" autocomplete="current-password" required /></label>
      <p v-if="loginError" class="error" role="alert">{{ loginError }}</p>
      <button type="submit" class="button primary" :disabled="loginBusy">{{ loginBusy ? '登录中…' : '登录' }}</button>
    </form>
  </ElDialog>
</template>
