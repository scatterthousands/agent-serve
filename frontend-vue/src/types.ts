export type Role = 'CUSTOMER' | 'SUPPORT' | 'ADMIN'

export interface User {
  id: string | number
  email: string
  name: string
  role: Role
}

export interface Product {
  id: string | number
  sku: string
  name: string
  brand: string
  category: string
  description: string
  features: string[]
  scenarios: string[]
  price: number
  stock: number
  active: boolean
  productActive?: boolean
  skuActive?: boolean
}

export interface OrderItem {
  id: string
  sku: string
  name: string
  quantity: number
  price: number
}

export interface Order {
  id: string
  status: string
  createdAt: string
  deliveredAt?: string
  items: OrderItem[]
}

export interface Logistics {
  orderId: string
  trackingNumber: string
  carrier: string
  status: string
  events: { at: string; description: string }[]
}

export interface ReturnRequest {
  id: string | number
  orderId: string
  orderItemId: string
  reason: string
  status: string
  createdAt: string
  history?: { status: string; note: string; createdAt: string }[]
}

export interface TicketMessage {
  id: string | number
  authorName: string
  message: string
  createdAt: string
}

export interface Ticket {
  id: string | number
  orderId?: string
  category: string
  priority: string
  subject: string
  summary?: string
  suggestedReply?: string
  description: string
  status: string
  assigneeId?: string | number
  createdAt: string
  messages?: TicketMessage[]
}

export interface Approval {
  approvalId: string
  kind: string
  orderId?: string
  orderItemId?: string
  reason?: string
  expiresAt: string
  description?: string
}

export interface Citation {
  source: string
  title: string
  excerpt?: string
}

export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
  createdAt?: string
  recommendations?: Product[]
  citations?: Citation[]
  aftersale?: ReturnRequest
  ticket?: Ticket
  traceId?: string
}

export interface ChatHistory {
  sessionId: string
  messages: ChatMessage[]
  pending: Approval | null
  lastOrderId?: string
}

export interface AgentResult {
  runId: string
  traceId: string
  sessionId: string
  message?: string
  recommendations?: Product[]
  citations?: Citation[]
  pending: Approval | null
  aftersale?: ReturnRequest
  ticket?: Ticket
}
