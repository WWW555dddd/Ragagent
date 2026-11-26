<script setup>
const stats = [
  { label: '今日提问', value: '1,286', trend: '+12.4%', up: true, color: 'cyan' },
  { label: '累计对话', value: '48,392', trend: '+3.1%', up: true, color: 'blue' },
  { label: '知识库文档', value: '1,074', trend: '+28', up: true, color: 'violet' },
  { label: '待处理反馈', value: '17', trend: '-6', up: false, color: 'amber' },
]

const weekly = [
  { day: '周一', value: 62 },
  { day: '周二', value: 84 },
  { day: '周三', value: 71 },
  { day: '周四', value: 95 },
  { day: '周五', value: 78 },
  { day: '周六', value: 46 },
  { day: '周日', value: 38 },
]
const maxVal = Math.max(...weekly.map((d) => d.value))

const hotQuestions = [
  { q: '如何配置知识库向量索引？', cat: '系统配置', count: 326, heat: '高' },
  { q: 'RAG 检索结果不理想怎么调优？', cat: '检索优化', count: 289, heat: '高' },
  { q: '支持哪些文档格式的导入？', cat: '功能咨询', count: 214, heat: '中' },
  { q: 'API 调用出现 401 如何排查？', cat: '接口问题', count: 173, heat: '中' },
  { q: '如何导出对话记录？', cat: '功能咨询', count: 128, heat: '低' },
]
</script>

<template>
  <div class="dashboard">
    <header class="page-head fade-up">
      <h2>仪表盘</h2>
      <p>AI 问答助手运行概览 · 数据每 5 分钟自动刷新</p>
    </header>

    <!-- 统计卡片 -->
    <section class="stat-grid">
      <div v-for="(s, i) in stats" :key="s.label" class="glass-card stat-card fade-up" :style="{ animationDelay: `${i * 0.06}s` }">
        <div class="stat-top">
          <span class="stat-label">{{ s.label }}</span>
          <i class="stat-bar" :class="s.color"></i>
        </div>
        <div class="stat-value">{{ s.value }}</div>
        <div class="stat-trend" :class="s.up ? 'up' : 'down'">
          <svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
            <path v-if="s.up" d="m6 15 6-6 6 6" />
            <path v-else d="m6 9 6 6 6-6" />
          </svg>
          {{ s.trend }}
          <span class="trend-note">较昨日</span>
        </div>
      </div>
    </section>

    <section class="panel-grid">
      <!-- 周提问趋势 -->
      <div class="glass-card panel fade-up" style="animation-delay: 0.18s">
        <div class="panel-head">
          <h3>本周提问趋势</h3>
          <span class="panel-tag">Q&A Trend</span>
        </div>
        <div class="chart">
          <div v-for="d in weekly" :key="d.day" class="chart-col">
            <span class="chart-val">{{ d.value }}</span>
            <div class="chart-track">
              <div class="chart-bar" :style="{ height: `${(d.value / maxVal) * 100}%` }"></div>
            </div>
            <span class="chart-day">{{ d.day }}</span>
          </div>
        </div>
      </div>

      <!-- 热门问题 -->
      <div class="glass-card panel fade-up" style="animation-delay: 0.24s">
        <div class="panel-head">
          <h3>热门问题 Top 5</h3>
          <span class="panel-tag">Hot Questions</span>
        </div>
        <ul class="hot-list">
          <li v-for="(h, i) in hotQuestions" :key="h.q">
            <span class="rank" :class="`r${i + 1}`">{{ i + 1 }}</span>
            <div class="hot-main">
              <p class="hot-q">{{ h.q }}</p>
              <span class="hot-cat">{{ h.cat }}</span>
            </div>
            <div class="hot-right">
              <span class="hot-count">{{ h.count }} 次</span>
              <i class="heat" :class="{ high: h.heat === '高', mid: h.heat === '中' }"></i>
            </div>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>

<style scoped>
.dashboard {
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

/* ===== 统计卡片 ===== */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}
.stat-card {
  padding: 18px 20px;
  transition: transform 0.25s, box-shadow 0.25s, border-color 0.25s;
}
.stat-card:hover {
  transform: translateY(-3px);
  border-color: var(--border-strong);
  box-shadow: 0 10px 34px rgba(34, 211, 238, 0.14), var(--glow-soft);
}
.stat-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.stat-label {
  font-size: 13px;
  color: var(--text-2);
}
.stat-bar {
  width: 26px;
  height: 4px;
  border-radius: 4px;
}
.stat-bar.cyan { background: #22d3ee; box-shadow: 0 0 10px rgba(34, 211, 238, 0.7); }
.stat-bar.blue { background: #3b82f6; box-shadow: 0 0 10px rgba(59, 130, 246, 0.7); }
.stat-bar.violet { background: #8b5cf6; box-shadow: 0 0 10px rgba(139, 92, 246, 0.7); }
.stat-bar.amber { background: #fbbf24; box-shadow: 0 0 10px rgba(251, 191, 36, 0.7); }

.stat-value {
  margin-top: 12px;
  font-size: 27px;
  font-weight: 700;
  font-family: 'Consolas', 'JetBrains Mono', monospace;
  letter-spacing: 0.5px;
}
.stat-trend {
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12.5px;
}
.stat-trend.up { color: var(--success); }
.stat-trend.down { color: var(--danger); }
.trend-note {
  color: var(--text-3);
  margin-left: 4px;
}

/* ===== 面板 ===== */
.panel-grid {
  display: grid;
  grid-template-columns: 3fr 2fr;
  gap: 16px;
  align-items: stretch;
}
.panel {
  padding: 20px 22px;
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 20px;
}
.panel-head h3 {
  font-size: 15px;
}
.panel-tag {
  font-size: 10px;
  letter-spacing: 2px;
  color: var(--text-3);
  border: 1px solid var(--border);
  padding: 3px 9px;
  border-radius: 999px;
}

/* 柱状图 */
.chart {
  display: flex;
  align-items: flex-end;
  gap: 14px;
  height: 200px;
  padding-top: 8px;
}
.chart-col {
  flex: 1;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 7px;
}
.chart-val {
  font-size: 11px;
  color: var(--text-3);
  font-family: 'Consolas', monospace;
}
.chart-track {
  flex: 1;
  width: 100%;
  max-width: 34px;
  display: flex;
  align-items: flex-end;
  border-radius: 8px;
  background: rgba(148, 163, 184, 0.06);
  overflow: hidden;
}
.chart-bar {
  width: 100%;
  border-radius: 8px 8px 3px 3px;
  background: linear-gradient(180deg, #22d3ee, #3b82f6);
  box-shadow: 0 0 14px rgba(34, 211, 238, 0.35);
  transition: height 0.6s cubic-bezier(0.22, 1, 0.36, 1);
}
.chart-col:hover .chart-bar {
  background: linear-gradient(180deg, #67e8f9, #6366f1);
  box-shadow: 0 0 20px rgba(34, 211, 238, 0.6);
}
.chart-day {
  font-size: 12px;
  color: var(--text-2);
}

/* 热门问题列表 */
.hot-list {
  list-style: none;
  display: flex;
  flex-direction: column;
}
.hot-list li {
  display: flex;
  align-items: center;
  gap: 13px;
  padding: 12px 6px;
  border-bottom: 1px dashed rgba(148, 163, 184, 0.14);
  transition: background 0.2s;
  border-radius: 8px;
}
.hot-list li:last-child {
  border-bottom: none;
}
.hot-list li:hover {
  background: var(--bg-hover);
}
.rank {
  width: 22px;
  height: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 700;
  color: var(--text-3);
  background: rgba(148, 163, 184, 0.1);
  flex-shrink: 0;
}
.rank.r1 { color: #22d3ee; background: rgba(34, 211, 238, 0.14); box-shadow: 0 0 10px rgba(34, 211, 238, 0.25); }
.rank.r2 { color: #3b82f6; background: rgba(59, 130, 246, 0.14); }
.rank.r3 { color: #8b5cf6; background: rgba(139, 92, 246, 0.14); }

.hot-main {
  flex: 1;
  min-width: 0;
}
.hot-q {
  font-size: 13.5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.hot-cat {
  display: inline-block;
  margin-top: 4px;
  font-size: 11px;
  color: var(--text-3);
  border: 1px solid var(--border);
  border-radius: 5px;
  padding: 1px 7px;
}
.hot-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.hot-count {
  font-size: 12px;
  color: var(--text-2);
  font-family: 'Consolas', monospace;
}
.heat {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--text-3);
}
.heat.high { background: var(--danger); box-shadow: 0 0 8px var(--danger); }
.heat.mid { background: var(--warning); box-shadow: 0 0 8px var(--warning); }

@media (max-width: 1100px) {
  .stat-grid { grid-template-columns: repeat(2, 1fr); }
  .panel-grid { grid-template-columns: 1fr; }
}
</style>
