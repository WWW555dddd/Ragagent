<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { loginApi } from '@/api/auth'

const router = useRouter()

const form = reactive({ account: '', password: '' })
const loading = ref(false)
const errorMsg = ref('')

async function handleLogin() {
  if (!form.account.trim() || !form.password.trim()) {
    errorMsg.value = '请输入账户和密码'
    return
  }
  errorMsg.value = ''
  loading.value = true
  try {
    const data = await loginApi({ username: form.account.trim(), password: form.password })
    localStorage.setItem('ai-admin-token', data.token)
    localStorage.setItem('ai-admin-user', form.account.trim())
    localStorage.setItem('ai-admin-avatar', data.avatar || '')
    router.push({ name: 'admin' })
  } catch (e) {
    errorMsg.value = e.message || '登录失败，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <!-- 背景装饰：网格 + 光斑 -->
    <div class="bg-grid"></div>
    <div class="bg-orb orb-1"></div>
    <div class="bg-orb orb-2"></div>
    <div class="bg-orb orb-3"></div>

    <div class="login-card glass-card fade-up">
      <div class="brand">
        <div class="logo-mark">
          <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2a4 4 0 0 1 4 4v1h1a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3v-6a3 3 0 0 1 3-3h1V6a4 4 0 0 1 4-4Z" />
            <circle cx="9" cy="12" r="1" fill="currentColor" stroke="none" />
            <circle cx="15" cy="12" r="1" fill="currentColor" stroke="none" />
            <path d="M9.5 15.5h5" />
          </svg>
        </div>
        <h1 class="title">AI 问答助手</h1>
        <p class="subtitle">MANAGEMENT CONSOLE · 管理端</p>
      </div>

      <form class="login-form" @submit.prevent="handleLogin">
        <label class="field">
          <span class="field-label">账户</span>
          <div class="input-wrap">
            <svg class="field-icon" viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <circle cx="12" cy="8" r="4" />
              <path d="M4 21c0-4 3.6-6.5 8-6.5s8 2.5 8 6.5" />
            </svg>
            <input v-model="form.account" class="tech-input" type="text" placeholder="请输入管理员账户" autocomplete="username" />
          </div>
        </label>

        <label class="field">
          <span class="field-label">密码</span>
          <div class="input-wrap">
            <svg class="field-icon" viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <rect x="4" y="10" width="16" height="10" rx="2" />
              <path d="M8 10V7a4 4 0 0 1 8 0v3" />
            </svg>
            <input v-model="form.password" class="tech-input" type="password" placeholder="请输入密码" autocomplete="current-password" />
          </div>
        </label>

        <p v-if="errorMsg" class="error-msg">
          <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" /><path d="M12 8v5M12 16.5v.01" />
          </svg>
          {{ errorMsg }}
        </p>

        <button class="btn-primary login-btn" type="submit" :disabled="loading">
          <span v-if="loading" class="spinner"></span>
          {{ loading ? '正在验证…' : '登 录' }}
        </button>
      </form>

      <p class="foot-tip">© 2026 AI QA Assistant · Secure Admin Portal</p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  position: relative;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: radial-gradient(ellipse at 20% 10%, #0d1830 0%, var(--bg-deep) 55%);
  overflow: hidden;
}

.bg-grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(56, 189, 248, 0.06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(56, 189, 248, 0.06) 1px, transparent 1px);
  background-size: 42px 42px;
  mask-image: radial-gradient(ellipse at center, black 30%, transparent 75%);
}

.bg-orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(90px);
  opacity: 0.5;
  animation: float 9s ease-in-out infinite;
}
.orb-1 {
  width: 340px; height: 340px;
  background: rgba(34, 211, 238, 0.28);
  top: -80px; left: 12%;
}
.orb-2 {
  width: 280px; height: 280px;
  background: rgba(139, 92, 246, 0.26);
  bottom: -60px; right: 14%;
  animation-delay: -3s;
}
.orb-3 {
  width: 200px; height: 200px;
  background: rgba(59, 130, 246, 0.3);
  bottom: 18%; left: 6%;
  animation-delay: -6s;
}
@keyframes float {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-26px) scale(1.06); }
}

.login-card {
  position: relative;
  z-index: 1;
  width: 410px;
  padding: 44px 40px 30px;
  border-radius: 22px;
  animation-delay: 0.1s;
}

.brand {
  text-align: center;
  margin-bottom: 30px;
}
.logo-mark {
  width: 58px;
  height: 58px;
  margin: 0 auto 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 16px;
  color: #fff;
  background: var(--gradient-primary);
  box-shadow: var(--glow-cyan), 0 8px 24px rgba(59, 130, 246, 0.35);
}
.title {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: 1px;
}
.subtitle {
  margin-top: 6px;
  font-size: 11px;
  letter-spacing: 3px;
  color: var(--text-3);
}

.login-form {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.field-label {
  font-size: 13px;
  color: var(--text-2);
}
.input-wrap {
  position: relative;
}
.field-icon {
  position: absolute;
  left: 14px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
  pointer-events: none;
}
.input-wrap .tech-input:focus + .field-icon {
  color: var(--primary);
}

.error-msg {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--danger);
}

.login-btn {
  width: 100%;
  margin-top: 4px;
}
.spinner {
  width: 15px;
  height: 15px;
  border: 2px solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}

.foot-tip {
  margin-top: 26px;
  text-align: center;
  font-size: 11px;
  letter-spacing: 1px;
  color: var(--text-3);
}
</style>
