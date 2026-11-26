import axios from 'axios'

/**
 * axios 实例：baseURL 走 vite 代理（/api → http://localhost:8090）
 * 后端统一返回 Result 结构 { code: "0"=成功, message, data }
 */
const request = axios.create({
  baseURL: '/api',
  timeout: 10000,
})

// 请求拦截器：自动携带 Sa-Token token（后端 token-name 为 Authorization，无 Bearer 前缀）
request.interceptors.request.use((config) => {
  const token = localStorage.getItem('ai-admin-token')
  if (token) config.headers.Authorization = token
  return config
})

// 清理本地登录态（ai-admin-auth 为旧版标志位，一并清掉兼容残留）
export function clearAuthLocal() {
  localStorage.removeItem('ai-admin-auth')
  localStorage.removeItem('ai-admin-token')
  localStorage.removeItem('ai-admin-user')
  localStorage.removeItem('ai-admin-avatar')
}

// 响应拦截器：统一拆包 Result，业务码非 "0" 时 reject 并透出 message
request.interceptors.response.use(
  (response) => {
    // 文件流式端点（responseType=blob）无 Result 包装，直接透传 Blob
    if (response.config.responseType === 'blob') return response.data
    const res = response.data
    if (res.code === '0') return res.data
    return Promise.reject(new Error(res.message || '请求失败'))
  },
  (error) => {
    const status = error.response?.status
    const message = error.response?.data?.message || error.message || '网络异常，请稍后重试'
    // 401 兜底：token 失效/未登录时清本地态并回登录页
    if (status === 401 || message.includes('未登录')) {
      clearAuthLocal()
      if (window.location.pathname !== '/login') window.location.href = '/login'
      return Promise.reject(new Error('未登录或登录已过期'))
    }
    return Promise.reject(new Error(message))
  },
)

export default request
