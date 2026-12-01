const statusNames: Record<string, string> = {
  PENDING: '待处理', PAID: '已付款', PROCESSING: '处理中', SHIPPED: '已发货',
  DELIVERED: '已签收', CANCELED: '已取消', CANCELLED: '已取消', COMPLETED: '已完成',
  IN_TRANSIT: '运输中', DELAYED: '配送延迟', EXCEPTION: '物流异常', OUT_FOR_DELIVERY: '派送中',
  REQUESTED: '待审核', APPROVED: '已通过', REJECTED: '已拒绝', RECEIVED: '已收货', REFUNDED: '已退款',
  OPEN: '待接管', IN_PROGRESS: '处理中', RESOLVED: '已解决', CLOSED: '已关闭',
  LOW: '低优先级', NORMAL: '普通', MEDIUM: '中优先级', HIGH: '高优先级', URGENT: '紧急',
  COMPLAINT: '投诉', LOGISTICS: '物流', AFTERSALE: '售后', OTHER: '其他', QUALITY: '质量问题',
}

export const categoryNames: Record<string, string> = {
  headphones: '耳机音频', keyboard: '机械键盘', mouse: '鼠标', powerbank: '移动电源',
}

export function statusName(status: string) {
  return statusNames[status] || status
}

const featureNames: Record<string, string> = {
  anc: '主动降噪', bluetooth: '蓝牙', wireless: '无线', 'low latency': '低延迟',
  'hot-swap': '热插拔', 'usb-c': 'USB-C', 'fast charging': '快充',
}

export function featureName(feature: string) {
  return featureNames[feature.toLowerCase()] || feature
}

export function money(price: number) {
  return new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' }).format(price)
}

export function dateTime(value?: string) {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.valueOf()) ? value : new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai' }).format(date)
}
