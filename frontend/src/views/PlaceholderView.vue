<script setup>
import { computed } from 'vue'

const props = defineProps({
  pageTitle: { type: String, default: '' },
  pageDesc: { type: String, default: '功能开发中，后续将在此展示相关数据与操作入口。' },
  icon: { type: String, default: '' },
})

const title = computed(() => props.pageTitle || '页面占位')
</script>

<template>
  <div class="page-wrap">
    <header class="page-head fade-up">
      <h2>{{ title }}</h2>
      <p>{{ pageDesc }}</p>
    </header>

    <div class="glass-card placeholder fade-up">
      <svg v-if="icon" viewBox="0 0 24 24" width="52" height="52" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round">
        <path :d="icon" />
      </svg>
      <svg v-else viewBox="0 0 24 24" width="52" height="52" fill="none" stroke="currentColor" stroke-width="1.2" stroke-linecap="round" stroke-linejoin="round">
        <rect x="3" y="4" width="18" height="14" rx="2" />
        <path d="M8 21h8M12 18v3" />
      </svg>
      <h3>{{ title }}</h3>
      <p>该模块正在建设中，敬请期待…</p>
    </div>
  </div>
</template>

<style scoped>
.page-wrap {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.page-head h2 {
  font-size: 20px;
  letter-spacing: 0.5px;
}
.page-head p {
  margin-top: 5px;
  font-size: 12.5px;
  color: var(--text-3);
}

.placeholder {
  height: 100%;
  min-height: 420px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  color: var(--text-3);
}
.placeholder h3 {
  font-size: 18px;
  color: var(--text-1);
}
.placeholder p {
  font-size: 13px;
}
.placeholder svg {
  color: var(--primary);
  opacity: 0.5;
}
</style>
