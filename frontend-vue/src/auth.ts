import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { api, requestBody } from './api'
import type { User } from './types'

const key = 'smartshop.auth'

function storedLogin(): { token: string; user: User } | null {
  try {
    return JSON.parse(sessionStorage.getItem(key) || 'null')
  } catch {
    return null
  }
}

export const useAuth = defineStore('auth', () => {
  const loginState = ref(storedLogin())
  const user = computed(() => loginState.value?.user ?? null)
  const token = computed(() => loginState.value?.token ?? null)
  const isStaff = computed(() => user.value?.role === 'SUPPORT' || user.value?.role === 'ADMIN')

  async function login(email: string, password: string) {
    loginState.value = await api<{ token: string; user: User }>('/auth/login', null, requestBody('POST', { email, password }))
    sessionStorage.setItem(key, JSON.stringify(loginState.value))
  }

  function logout() {
    loginState.value = null
    sessionStorage.removeItem(key)
  }

  return { user, token, isStaff, login, logout }
})
