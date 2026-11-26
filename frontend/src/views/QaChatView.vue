<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { getKnowledgeBasesApi } from '@/api/knowledge'
import {
  askQuestionApi,
  deleteQaConversationApi,
  getQaConversationDetailApi,
  getQaConversationsApi,
  getQaRecommendationsApi,
  renameQaConversationApi,
} from '@/api/qa'
import { featureFlags } from '@/config/features'

const SELECTED_KB_KEY = 'ai-qa-selected-kb'

const knowledgeBases = ref([])
const selectedKbId = ref(localStorage.getItem(SELECTED_KB_KEY) || '')
const kbLoading = ref(false)
const kbError = ref('')

const messages = ref([])
const question = ref('')
const sending = ref(false)
const conversationId = ref(newConversationId())
const chatScrollRef = ref(null)
const copiedId = ref(null)
let messageSequence = 0

const historyOpen = ref(globalThis.innerWidth > 900)
const historyItems = ref([])
const historyLoading = ref(false)
const historyError = ref('')
const historyCurrent = ref(1)
const historyPages = ref(0)
const historyTotal = ref(0)
const selectedConversationId = ref('')
const historyDetailLoading = ref(false)

const renameDialog = ref({
  open: false,
  id: '',
  title: '',
  submitting: false,
  error: '',
})

const deleteDialog = ref({
  open: false,
  item: null,
  submitting: false,
  error: '',
})

const selectedKb = computed(() =>
  knowledgeBases.value.find((item) => item.id === selectedKbId.value) || null,
)

const userName = computed(() => localStorage.getItem('ai-admin-user') || 'U')

const canSend = computed(
  () => Boolean(selectedKb.value && question.value.trim() && !sending.value),
)

const suggestions = [
  '如何创建知识库并上传文档？',
  '知识库检索结果不准确时应该怎么排查？',
  '请总结当前知识库的核心内容',
]

watch(selectedKbId, (value) => {
  if (value) localStorage.setItem(SELECTED_KB_KEY, value)
  else localStorage.removeItem(SELECTED_KB_KEY)
})

async function loadKnowledgeBases() {
  kbLoading.value = true
  kbError.value = ''
  try {
    const all = []
    let current = 1
    let pages = 1
    do {
      const page = await getKnowledgeBasesApi({ current, size: 100 })
      all.push(...(page?.records || []))
      pages = Number(page?.pages || 1)
      current += 1
    } while (current <= pages)

    knowledgeBases.value = all
    if (!all.some((item) => item.id === selectedKbId.value)) {
      selectedKbId.value = all[0]?.id || ''
    }
  } catch (error) {
    kbError.value = error.message || '知识库列表加载失败'
  } finally {
    kbLoading.value = false
  }
}

async function submitQuestion(text = question.value) {
  const content = String(text || '').trim()
  if (!content || !selectedKb.value || sending.value) return

  const userMessage = {
    id: ++messageSequence,
    role: 'user',
    content,
    time: new Date(),
  }
  const assistantMessage = {
    id: ++messageSequence,
    role: 'assistant',
    content: '',
    references: [],
    trace: null,
    loading: true,
    error: false,
    sourcesOpen: false,
    recommendations: [],
    time: new Date(),
  }

  messages.value.push(userMessage, assistantMessage)
  question.value = ''
  sending.value = true
  await scrollToBottom()

  try {
    const result = await askQuestionApi({
      collectionName: selectedKb.value.collectionName,
      question: content,
      conversationId: conversationId.value,
    })
    Object.assign(assistantMessage, {
      content: result?.answer || '模型未返回内容。',
      references: result?.references || [],
      trace: result?.trace || null,
      loading: false,
    })
    loadRecommendations(assistantMessage, conversationId.value)
  } catch (error) {
    Object.assign(assistantMessage, {
      content: error.message || '问答请求失败，请稍后重试。',
      loading: false,
      error: true,
    })
  } finally {
    sending.value = false
    await loadHistory(true)
    await scrollToBottom()
  }
}

function handleKeydown(event) {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault()
    submitQuestion()
  }
}

async function loadRecommendations(message, currentConversationId) {
  try {
    message.recommendations = await getQaRecommendationsApi({
      conversationId: currentConversationId,
      count: 3,
    })
  } catch {
    message.recommendations = []
  }
}

function newConversation() {
  if (sending.value) return
  messages.value = []
  question.value = ''
  copiedId.value = null
  conversationId.value = newConversationId()
  selectedConversationId.value = ''
  if (globalThis.innerWidth <= 900) historyOpen.value = false
}

function newConversationId() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  return `qa-${Date.now()}-${Math.random().toString(16).slice(2)}`
}

function useSuggestion(text) {
  if (sending.value || !selectedKb.value) return
  submitQuestion(text)
}

async function scrollToBottom() {
  await nextTick()
  const element = chatScrollRef.value
  if (element) element.scrollTop = element.scrollHeight
}

async function copyAnswer(message) {
  try {
    await navigator.clipboard.writeText(message.content)
    copiedId.value = message.id
    window.setTimeout(() => {
      if (copiedId.value === message.id) copiedId.value = null
    }, 1600)
  } catch {
    copiedId.value = null
  }
}

function toggleSources(message) {
  message.sourcesOpen = !message.sourcesOpen
}

function formatTime(value) {
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
  })
}

function formatScore(score) {
  return Number.isFinite(Number(score)) ? Number(score).toFixed(3) : '—'
}

async function loadHistory(reset = true) {
  if (reset) {
    historyCurrent.value = 1
    historyItems.value = []
  }
  historyLoading.value = true
  historyError.value = ''
  try {
    const data = await getQaConversationsApi({
      current: historyCurrent.value,
      size: 20,
    })
    historyItems.value = reset
      ? (data?.records || [])
      : [...historyItems.value, ...(data?.records || [])]
    historyPages.value = Number(data?.pages || 0)
    historyTotal.value = Number(data?.total || 0)
    const current = historyItems.value.find(
      (item) => item.conversationKey === conversationId.value,
    )
    if (current) selectedConversationId.value = current.id
  } catch (error) {
    historyError.value = error.message || '历史对话加载失败'
  } finally {
    historyLoading.value = false
  }
}

async function loadMoreHistory() {
  if (historyLoading.value || historyCurrent.value >= historyPages.value) return
  historyCurrent.value += 1
  await loadHistory(false)
}

async function openHistoryConversation(item) {
  if (sending.value) return
  historyDetailLoading.value = true
  try {
    const data = await getQaConversationDetailApi(item.id)
    selectedConversationId.value = item.id
    conversationId.value = data.conversationKey
    messages.value = (data.messages || []).map((message) => ({
      id: `history-${message.id}`,
      role: message.role === 'USER' ? 'user' : 'assistant',
      content: message.content || '',
      time: message.createTime ? new Date(message.createTime) : new Date(),
      references: message.references || [],
      trace: message.trace || null,
      loading: false,
      error: false,
      sourcesOpen: false,
      recommendations: [],
    }))
    messageSequence += messages.value.length
    if (globalThis.innerWidth <= 900) historyOpen.value = false
    await scrollToBottom()
  } catch (error) {
    historyError.value = error.message || '历史对话加载失败'
  } finally {
    historyDetailLoading.value = false
  }
}

function openHistoryRename(item) {
  renameDialog.value = {
    open: true,
    id: item.id,
    title: item.title || '',
    submitting: false,
    error: '',
  }
}

async function confirmHistoryRename() {
  const title = renameDialog.value.title.trim()
  if (!title) {
    renameDialog.value.error = '请输入对话标题'
    return
  }
  renameDialog.value.submitting = true
  renameDialog.value.error = ''
  try {
    await renameQaConversationApi(renameDialog.value.id, title)
    renameDialog.value.open = false
    await loadHistory(true)
  } catch (error) {
    renameDialog.value.error = error.message || '重命名失败'
  } finally {
    renameDialog.value.submitting = false
  }
}

function openHistoryDelete(item) {
  deleteDialog.value = {
    open: true,
    item,
    submitting: false,
    error: '',
  }
}

async function confirmHistoryDelete() {
  const item = deleteDialog.value.item
  if (!item) return
  deleteDialog.value.submitting = true
  deleteDialog.value.error = ''
  try {
    await deleteQaConversationApi(item.id)
    if (item.conversationKey === conversationId.value) newConversation()
    deleteDialog.value.open = false
    await loadHistory(true)
  } catch (error) {
    deleteDialog.value.error = error.message || '删除失败'
  } finally {
    deleteDialog.value.submitting = false
  }
}

function formatHistoryTime(value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

onMounted(() => {
  loadKnowledgeBases()
  loadHistory()
})
</script>

<template>
  <div class="qa-page">
    <header class="page-head fade-up">
      <div>
        <div class="title-row">
          <h2>智能问答</h2>
          <span class="live-badge"><i></i> RAG Online</span>
        </div>
        <p>
          基于知识库的混合检索问答 · 向量 / BM25{{ featureFlags.knowledgeGraph ? ' / 知识图谱' : '' }} / RRF / Cross Encoder
        </p>
      </div>
      <div class="header-actions">
        <button class="history-toggle" :class="{ active: historyOpen }" @click="historyOpen = !historyOpen">
          <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7M3 4v5h5" /><path d="M12 7v5l3 2" />
          </svg>
          历史对话
          <b>{{ historyTotal }}</b>
        </button>
        <button class="btn-ghost new-btn" :disabled="sending" @click="newConversation">
          <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 5v14M5 12h14" />
          </svg>
          新对话
        </button>
      </div>
    </header>

    <div class="qa-workspace fade-up" :class="{ 'history-hidden': !historyOpen }">
      <aside class="glass-card history-panel">
        <div class="history-head">
          <div>
            <strong>历史对话</strong>
            <span>{{ historyTotal }} 条</span>
          </div>
          <button title="刷新历史" @click="loadHistory(true)">
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 11a8 8 0 1 0-2.3 6" /><path d="M20 4v7h-7" />
            </svg>
          </button>
        </div>
        <div class="history-list">
          <div v-if="historyLoading && historyItems.length === 0" class="history-state">
            <span class="history-loading"></span>
            <p>加载历史…</p>
          </div>
          <div v-else-if="historyItems.length === 0" class="history-state">
            <p>{{ historyError || '暂无历史对话' }}</p>
          </div>
          <div
            v-for="item in historyItems"
            :key="item.id"
            class="history-item"
            :class="{ active: selectedConversationId === item.id }"
          >
            <button class="history-main" :disabled="sending || historyDetailLoading" @click="openHistoryConversation(item)">
              <strong>{{ item.title }}</strong>
              <span>{{ formatHistoryTime(item.lastMessageAt || item.updateTime) }}</span>
              <em>{{ Math.ceil((item.messageCount || 0) / 2) }} 轮</em>
            </button>
            <div class="history-item-actions">
              <button title="重命名" @click="openHistoryRename(item)">
                <svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
                </svg>
              </button>
              <button class="danger" title="删除" @click="openHistoryDelete(item)">
                <svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6M10 11v5M14 11v5" />
                </svg>
              </button>
            </div>
          </div>
          <button
            v-if="historyCurrent < historyPages"
            class="history-more"
            :disabled="historyLoading"
            @click="loadMoreHistory"
          >
            {{ historyLoading ? '加载中…' : '加载更多' }}
          </button>
        </div>
      </aside>

      <section class="glass-card chat-shell">
      <div class="chat-toolbar">
        <div class="kb-selector">
          <span class="selector-label">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M4 19V5a2 2 0 0 1 2-2h13v18H6a2 2 0 0 1-2-2Zm0 0a2 2 0 0 1 2-2h13" />
            </svg>
            检索知识库
          </span>
          <select v-model="selectedKbId" class="kb-select" :disabled="kbLoading || sending">
            <option value="" disabled>{{ kbLoading ? '正在加载知识库…' : '请选择知识库' }}</option>
            <option v-for="kb in knowledgeBases" :key="kb.id" :value="kb.id">
              {{ kb.name }}
            </option>
          </select>
        </div>

        <div v-if="selectedKb" class="kb-meta">
          <span class="meta-dot"></span>
          <code>{{ selectedKb.collectionName }}</code>
          <span>{{ selectedKb.documentCount ?? 0 }} 个文档</span>
        </div>
        <p v-else-if="kbError" class="toolbar-error">{{ kbError }}</p>
        <p v-else-if="!kbLoading" class="toolbar-empty">暂无知识库，请先创建知识库并完成文档分块。</p>
      </div>

      <div ref="chatScrollRef" class="chat-scroll">
        <div v-if="messages.length === 0" class="welcome">
          <div class="orb">
            <div class="orb-ring ring-a"></div>
            <div class="orb-ring ring-b"></div>
            <svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3a7 7 0 0 0-7 7v4a3 3 0 0 0 3 3h1v-7H6v-3a6 6 0 0 1 12 0v3h-3v7h1a3 3 0 0 0 3-3v-4a7 7 0 0 0-7-7Z" />
              <path d="M12 17v4" />
            </svg>
          </div>
          <h3>今天想了解什么？</h3>
          <p>
            选择一个知识库后提问。系统会融合语义检索与关键词检索结果，
            重排最相关的 5 个片段作为回答依据。
          </p>
          <div class="pipeline">
            <span>Embedding</span><i></i>
            <span>{{ featureFlags.knowledgeGraph ? 'pgvector + BM25 + 知识图谱' : 'pgvector + BM25' }}</span><i></i>
            <span>RRF Top30</span><i></i>
            <span>Rerank Top5</span>
          </div>
          <div class="suggestions">
            <button
              v-for="suggestion in suggestions"
              :key="suggestion"
              class="suggestion-card"
              :disabled="!selectedKb || sending"
              @click="useSuggestion(suggestion)"
            >
              <span>{{ suggestion }}</span>
              <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <path d="m9 18 6-6-6-6" />
              </svg>
            </button>
          </div>
        </div>

        <div v-else class="message-list">
          <article
            v-for="message in messages"
            :key="message.id"
            class="message"
            :class="message.role"
          >
            <div class="avatar" :class="message.role">
              <svg v-if="message.role === 'assistant'" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <rect x="4" y="6" width="16" height="13" rx="4" />
                <path d="M9 11h.01M15 11h.01M9 15h6M12 2v4" />
              </svg>
              <span v-else>{{ userName.charAt(0).toUpperCase() }}</span>
            </div>

            <div class="message-main">
              <div class="message-meta">
                <strong>{{ message.role === 'assistant' ? '知识助手' : '我' }}</strong>
                <span>{{ formatTime(message.time) }}</span>
              </div>

              <div class="bubble" :class="{ error: message.error }">
                <div v-if="message.loading" class="typing">
                  <span></span><span></span><span></span>
                  <em>正在检索与生成答案…</em>
                </div>
                <p v-else class="answer-text">{{ message.content }}</p>

                <button
                  v-if="message.role === 'assistant' && !message.loading && !message.error"
                  class="copy-btn"
                  type="button"
                  @click="copyAnswer(message)"
                >
                  <svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="8" y="8" width="12" height="12" rx="2" />
                    <path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2" />
                  </svg>
                  {{ copiedId === message.id ? '已复制' : '复制' }}
                </button>
              </div>

              <div
                v-if="message.role === 'assistant' && message.references?.length"
                class="sources"
              >
                <button class="sources-toggle" type="button" @click="toggleSources(message)">
                  <span>
                    <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M6 3h9l4 4v14H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z" />
                      <path d="M14 3v5h5M8 13h8M8 17h6" />
                    </svg>
                    参考资料 {{ message.references.length }} 条
                  </span>
                  <svg class="chev" :class="{ open: message.sourcesOpen }" viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m9 18 6-6-6-6" />
                  </svg>
                </button>

                <transition name="sources">
                  <div v-if="message.sourcesOpen" class="source-list">
                    <article
                      v-for="(source, index) in message.references"
                      :key="source.chunkId || index"
                      class="source-card"
                    >
                      <div class="source-head">
                        <span class="source-index">资料 {{ index + 1 }}</span>
                        <strong>{{ source.docName || '未知文档' }}</strong>
                        <span v-if="source.chunkIndex !== null && source.chunkIndex !== undefined" class="source-chunk">
                          #{{ source.chunkIndex }}
                        </span>
                        <span class="source-score">相关度 {{ formatScore(source.rerankScore) }}</span>
                      </div>
                      <p>{{ source.content }}</p>
                    </article>
                  </div>
                </transition>
              </div>

              <div v-if="message.trace" class="trace">
                <span
                  v-if="message.trace.originalQuestion !== message.trace.rewrittenQuestion"
                  class="rewrite-trace"
                  :title="`关键词改写来源：${message.trace.keywordMappingSource || '—'}`"
                >
                  关键词改写
                  <b>{{ message.trace.originalQuestion }}</b>
                  →
                  <b>{{ message.trace.rewrittenQuestion }}</b>
                </span>
                <span>向量 <b>{{ message.trace.vectorHits }}</b></span>
                <span>BM25 <b>{{ message.trace.bm25Hits }}</b></span>
                <span v-if="featureFlags.knowledgeGraph">图谱 <b>{{ message.trace.graphHits }}</b></span>
                <span>RRF <b>{{ message.trace.rrfCandidates }}</b></span>
                <span>精排 <b>{{ message.trace.rerankHits }}</b></span>
                <span>{{ message.trace.elapsedMs }} ms</span>
              </div>
              <div
                v-if="message.trace?.selectedIntentCodes?.length || message.trace?.routeMode"
                class="intent-route"
              >
                <span class="route-badge">{{ message.trace.routeMode || 'UNKNOWN' }}</span>
                <span
                  v-for="(code, index) in message.trace.selectedIntentCodes || []"
                  :key="code"
                  class="intent-chip"
                  :title="message.trace.selectedIntentPaths?.[index] || code"
                >
                  {{ code }}
                  <em v-if="message.trace.selectedIntentKinds?.[index]">
                    {{ message.trace.selectedIntentKinds[index] }}
                  </em>
                </span>
                <span v-if="!message.trace.selectedIntentCodes?.length" class="intent-empty">
                  无确定意图，已走兜底
                </span>
              </div>
              <div
                v-if="message.trace?.subQuestions?.length > 1"
                class="sub-questions"
              >
                <span>子问题</span>
                <code v-for="sub in message.trace.subQuestions" :key="sub">{{ sub }}</code>
              </div>
              <div
                v-if="message.role === 'assistant' && message.recommendations?.length"
                class="recommended-questions"
              >
                <span>你可能还想问</span>
                <button
                  v-for="recommendation in message.recommendations"
                  :key="recommendation"
                  :disabled="sending || !selectedKb"
                  @click="useSuggestion(recommendation)"
                >
                  {{ recommendation }}
                </button>
              </div>
            </div>
          </article>
        </div>
      </div>

      <form class="composer" @submit.prevent="submitQuestion()">
        <div class="composer-box">
          <textarea
            v-model="question"
            class="question-input"
            rows="1"
            :disabled="!selectedKb || sending"
            :placeholder="selectedKb ? '输入你的问题，Enter 发送，Shift + Enter 换行…' : '请先选择知识库'"
            @keydown="handleKeydown"
          ></textarea>
          <button class="send-btn" type="submit" :disabled="!canSend" title="发送">
            <svg v-if="!sending" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m22 2-7 20-4-9-9-4Z" /><path d="M22 2 11 13" />
            </svg>
            <span v-else class="send-loading"></span>
          </button>
        </div>
        <div class="composer-foot">
          <span>回答仅基于所选知识库，请核对关键结论。</span>
          <span class="mono">RAG v1 · Top 5</span>
        </div>
      </form>
    </section>
    </div>

    <transition name="modal">
      <div v-if="renameDialog.open" class="modal-mask" @click.self="renameDialog.open = false">
        <div class="modal glass-card">
          <h3>重命名对话</h3>
          <input v-model="renameDialog.title" class="tech-input plain" maxlength="128" />
          <p v-if="renameDialog.error" class="modal-error">{{ renameDialog.error }}</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="renameDialog.open = false">取消</button>
            <button class="btn-primary small" :disabled="renameDialog.submitting" @click="confirmHistoryRename">
              {{ renameDialog.submitting ? '保存中…' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </transition>

    <transition name="modal">
      <div v-if="deleteDialog.open" class="modal-mask" @click.self="deleteDialog.open = false">
        <div class="modal glass-card delete-modal">
          <h3>删除对话</h3>
          <p>确定删除「{{ deleteDialog.item?.title }}」及其全部消息吗？该操作不可恢复。</p>
          <p v-if="deleteDialog.error" class="modal-error">{{ deleteDialog.error }}</p>
          <div class="modal-actions">
            <button class="btn-ghost" @click="deleteDialog.open = false">取消</button>
            <button class="btn-danger" :disabled="deleteDialog.submitting" @click="confirmHistoryDelete">
              {{ deleteDialog.submitting ? '删除中…' : '确认删除' }}
            </button>
          </div>
        </div>
      </div>
    </transition>
  </div>
</template>

<style scoped>
.qa-page {
  height: calc(100vh - var(--topbar-h) - 48px);
  min-height: 620px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 20px;
}
.title-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.page-head h2 {
  font-size: 20px;
  letter-spacing: 0.5px;
}
.page-head p {
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--text-3);
}
.live-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 9px;
  border: 1px solid rgba(52, 211, 153, 0.24);
  border-radius: 999px;
  color: var(--success);
  background: rgba(52, 211, 153, 0.08);
  font-size: 10px;
  letter-spacing: 0.8px;
}
.live-badge i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
  box-shadow: 0 0 7px var(--success);
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 9px;
}
.history-toggle {
  height: 38px;
  padding: 0 12px;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(145, 163, 190, 0.04);
  color: var(--text-2);
  font-size: 12px;
  cursor: pointer;
}
.history-toggle:hover,
.history-toggle.active {
  color: var(--primary);
  border-color: var(--border-strong);
}
.history-toggle b {
  min-width: 18px;
  padding: 1px 5px;
  border-radius: 999px;
  background: rgba(34, 211, 238, 0.1);
  color: var(--primary);
  font: 9px 'Consolas', monospace;
}
.new-btn {
  height: 38px;
  padding: 0 15px;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: rgba(145, 163, 190, 0.05);
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
  transition: 0.2s ease;
}
.new-btn:hover:not(:disabled) {
  color: var(--primary);
  border-color: var(--border-strong);
  box-shadow: var(--glow-cyan);
}
.new-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.qa-workspace {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 250px minmax(0, 1fr);
  gap: 14px;
}
.qa-workspace.history-hidden {
  grid-template-columns: minmax(0, 1fr);
}
.history-hidden .history-panel {
  display: none;
}
.history-panel {
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.history-head {
  min-height: 52px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 13px;
  border-bottom: 1px solid var(--border);
}
.history-head > div {
  display: flex;
  align-items: baseline;
  gap: 7px;
}
.history-head strong {
  font-size: 12.5px;
}
.history-head span {
  color: var(--text-3);
  font-size: 9px;
}
.history-head > button {
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.history-head > button:hover {
  color: var(--primary);
  background: var(--bg-hover);
}
.history-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 7px;
}
.history-item {
  position: relative;
  display: flex;
  align-items: center;
  border: 1px solid transparent;
  border-radius: 9px;
  transition: 0.18s;
}
.history-item:hover {
  background: var(--bg-hover);
}
.history-item.active {
  border-color: rgba(34, 211, 238, 0.2);
  background: rgba(34, 211, 238, 0.06);
}
.history-main {
  min-width: 0;
  flex: 1;
  padding: 10px 7px 10px 10px;
  border: none;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.history-main strong {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
  font-size: 10.5px;
  font-weight: 500;
}
.history-main span {
  display: inline-block;
  margin-top: 5px;
  color: var(--text-3);
  font-size: 8.5px;
}
.history-main em {
  margin-left: 7px;
  color: var(--text-3);
  font-size: 8px;
  font-style: normal;
}
.history-item-actions {
  display: none;
  gap: 2px;
  padding-right: 5px;
}
.history-item:hover .history-item-actions,
.history-item.active .history-item-actions {
  display: flex;
}
.history-item-actions button {
  width: 22px;
  height: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 5px;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.history-item-actions button:hover {
  color: var(--primary);
  background: rgba(148, 163, 184, 0.08);
}
.history-item-actions button.danger:hover {
  color: var(--danger);
}
.history-state {
  min-height: 180px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--text-3);
  font-size: 9.5px;
  text-align: center;
}
.history-loading {
  width: 19px;
  height: 19px;
  border: 2px solid rgba(34, 211, 238, 0.14);
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 0.75s linear infinite;
}
.history-more {
  width: calc(100% - 8px);
  height: 31px;
  margin: 7px 4px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: transparent;
  color: var(--text-3);
  font-size: 9.5px;
  cursor: pointer;
}
.history-more:hover {
  color: var(--primary);
  border-color: var(--border-strong);
}

.chat-shell {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  position: relative;
}
.chat-shell::before {
  content: '';
  position: absolute;
  width: 420px;
  height: 220px;
  top: -150px;
  right: -80px;
  border-radius: 50%;
  background: rgba(59, 130, 246, 0.13);
  filter: blur(65px);
  pointer-events: none;
}

.chat-toolbar {
  min-height: 62px;
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 20px;
  border-bottom: 1px solid var(--border);
  background: rgba(7, 13, 25, 0.35);
  position: relative;
  z-index: 2;
}
.kb-selector {
  display: flex;
  align-items: center;
  gap: 10px;
}
.selector-label {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  color: var(--text-3);
  white-space: nowrap;
}
.selector-label svg {
  color: var(--primary);
}
.kb-select {
  min-width: 220px;
  height: 36px;
  padding: 0 34px 0 12px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: rgba(6, 10, 20, 0.72);
  color: var(--text-1);
  font-size: 13px;
  outline: none;
  cursor: pointer;
  transition: border-color 0.2s, box-shadow 0.2s;
}
.kb-select:focus {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 3px rgba(34, 211, 238, 0.1);
}
.kb-meta {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text-3);
  font-size: 11.5px;
}
.kb-meta code {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
  font-family: 'Consolas', 'JetBrains Mono', monospace;
}
.meta-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
  box-shadow: 0 0 6px rgba(52, 211, 153, 0.7);
}
.toolbar-error {
  color: var(--danger);
  font-size: 12px;
}
.toolbar-empty {
  color: var(--warning);
  font-size: 12px;
}

.chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px clamp(20px, 5vw, 74px);
  scroll-behavior: smooth;
}
.welcome {
  min-height: 100%;
  max-width: 720px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 22px 0 40px;
}
.orb {
  width: 76px;
  height: 76px;
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  border-radius: 24px;
  color: #dffbff;
  background: linear-gradient(145deg, rgba(34, 211, 238, 0.18), rgba(99, 102, 241, 0.12));
  border: 1px solid rgba(34, 211, 238, 0.32);
  box-shadow: 0 0 42px rgba(34, 211, 238, 0.2), inset 0 0 24px rgba(34, 211, 238, 0.08);
  margin-bottom: 20px;
}
.orb-ring {
  position: absolute;
  inset: -10px;
  border-radius: 30px;
  border: 1px solid rgba(34, 211, 238, 0.12);
}
.ring-a {
  animation: breathe 3.2s ease-in-out infinite;
}
.ring-b {
  inset: -20px;
  opacity: 0.55;
  animation: breathe 3.2s 1.2s ease-in-out infinite;
}
@keyframes breathe {
  0%, 100% { transform: scale(0.96); opacity: 0.35; }
  50% { transform: scale(1.04); opacity: 0.7; }
}
.welcome h3 {
  font-size: 24px;
  letter-spacing: 0.5px;
}
.welcome > p {
  max-width: 590px;
  margin-top: 11px;
  color: var(--text-3);
  font-size: 13px;
  line-height: 1.8;
}
.pipeline {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 18px 0 24px;
  flex-wrap: wrap;
  justify-content: center;
}
.pipeline span {
  padding: 4px 9px;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.05);
  color: var(--text-2);
  font-size: 10.5px;
  letter-spacing: 0.2px;
}
.pipeline i {
  width: 16px;
  height: 1px;
  background: linear-gradient(90deg, var(--primary), rgba(34, 211, 238, 0.1));
}
.suggestions {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.suggestion-card {
  min-height: 74px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 13px 15px;
  border: 1px solid var(--border);
  border-radius: 13px;
  background: rgba(148, 163, 184, 0.04);
  color: var(--text-2);
  text-align: left;
  font-size: 12.5px;
  line-height: 1.55;
  cursor: pointer;
  transition: 0.22s ease;
}
.suggestion-card svg {
  flex-shrink: 0;
  color: var(--text-3);
}
.suggestion-card:hover:not(:disabled) {
  transform: translateY(-2px);
  color: var(--text-1);
  border-color: var(--border-strong);
  background: rgba(34, 211, 238, 0.06);
  box-shadow: 0 10px 26px rgba(34, 211, 238, 0.09);
}
.suggestion-card:hover:not(:disabled) svg {
  color: var(--primary);
}
.suggestion-card:disabled {
  cursor: not-allowed;
  opacity: 0.48;
}

.message-list {
  max-width: 920px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 24px;
}
.message {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.message.user {
  flex-direction: row-reverse;
}
.avatar {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 10px;
  font-size: 13px;
  font-weight: 700;
}
.avatar.assistant {
  color: var(--primary);
  border: 1px solid rgba(34, 211, 238, 0.28);
  background: rgba(34, 211, 238, 0.09);
  box-shadow: 0 0 16px rgba(34, 211, 238, 0.12);
}
.avatar.user {
  color: #fff;
  background: linear-gradient(135deg, #3b82f6, #8b5cf6);
}
.message-main {
  width: min(82%, 780px);
}
.message.user .message-main {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.message-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 7px;
  font-size: 11px;
  color: var(--text-3);
}
.message-meta strong {
  font-size: 12px;
  color: var(--text-2);
  font-weight: 600;
}
.bubble {
  width: fit-content;
  min-width: 90px;
  position: relative;
  padding: 14px 16px;
  border: 1px solid var(--border);
  border-radius: 4px 14px 14px 14px;
  background: rgba(17, 28, 51, 0.72);
  color: var(--text-1);
}
.message.user .bubble {
  border-radius: 14px 4px 14px 14px;
  border-color: rgba(59, 130, 246, 0.24);
  background: linear-gradient(135deg, rgba(37, 99, 235, 0.18), rgba(99, 102, 241, 0.12));
}
.bubble.error {
  border-color: rgba(248, 113, 113, 0.28);
  background: rgba(127, 29, 29, 0.12);
  color: #fecaca;
}
.answer-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 13.5px;
  line-height: 1.78;
}
.copy-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 10px;
  padding: 3px 7px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--text-3);
  font-size: 10.5px;
  cursor: pointer;
  transition: 0.18s;
}
.copy-btn:hover {
  color: var(--primary);
  border-color: var(--border);
  background: rgba(34, 211, 238, 0.05);
}
.typing {
  min-height: 24px;
  display: flex;
  align-items: center;
  gap: 5px;
  color: var(--text-3);
}
.typing span {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--primary);
  animation: typing-bounce 1.2s infinite ease-in-out;
}
.typing span:nth-child(2) { animation-delay: 0.15s; }
.typing span:nth-child(3) { animation-delay: 0.3s; }
.typing em {
  margin-left: 7px;
  font-style: normal;
  font-size: 12px;
}
@keyframes typing-bounce {
  0%, 60%, 100% { transform: translateY(0); opacity: 0.4; }
  30% { transform: translateY(-4px); opacity: 1; }
}

.sources {
  margin-top: 10px;
  border: 1px solid var(--border);
  border-radius: 11px;
  background: rgba(6, 10, 20, 0.32);
  overflow: hidden;
}
.sources-toggle {
  width: 100%;
  height: 38px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px;
  border: none;
  background: transparent;
  color: var(--text-3);
  font-size: 11.5px;
  cursor: pointer;
}
.sources-toggle > span {
  display: inline-flex;
  align-items: center;
  gap: 7px;
}
.sources-toggle:hover {
  color: var(--primary);
}
.sources-toggle .chev {
  transition: transform 0.2s;
}
.sources-toggle .chev.open {
  transform: rotate(90deg);
  color: var(--primary);
}
.source-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 0 10px 10px;
}
.source-card {
  padding: 11px 12px;
  border: 1px solid rgba(148, 163, 184, 0.1);
  border-radius: 9px;
  background: rgba(148, 163, 184, 0.035);
}
.source-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.source-head strong {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11.5px;
  color: var(--text-2);
}
.source-index {
  padding: 2px 6px;
  border-radius: 4px;
  background: rgba(34, 211, 238, 0.1);
  color: var(--primary);
  font-size: 10px;
  white-space: nowrap;
}
.source-chunk {
  color: var(--text-3);
  font-size: 10px;
  font-family: 'Consolas', monospace;
}
.source-score {
  margin-left: auto;
  color: var(--text-3);
  font-size: 10px;
  white-space: nowrap;
}
.source-card p {
  margin-top: 7px;
  color: var(--text-3);
  font-size: 11.5px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.trace {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-top: 8px;
  padding-left: 2px;
  color: var(--text-3);
  font-size: 10px;
}
.rewrite-trace {
  width: 100%;
  display: block;
  padding: 6px 8px;
  border: 1px solid rgba(34, 211, 238, 0.13);
  border-radius: 7px;
  background: rgba(34, 211, 238, 0.045);
  color: var(--primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rewrite-trace b {
  color: var(--text-2);
}
.trace b {
  color: var(--text-2);
  font-family: 'Consolas', monospace;
  font-weight: 600;
}
.intent-route {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 7px;
}
.route-badge {
  padding: 3px 7px;
  border: 1px solid rgba(96, 165, 250, 0.22);
  border-radius: 5px;
  color: #93c5fd;
  background: rgba(96, 165, 250, 0.06);
  font: 8.5px 'Consolas', monospace;
}
.intent-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 7px;
  border: 1px solid var(--border);
  border-radius: 5px;
  color: var(--text-2);
  background: rgba(148, 163, 184, 0.035);
  font: 9px 'Consolas', monospace;
}
.intent-chip em {
  color: var(--primary);
  font-style: normal;
  font-size: 8px;
}
.intent-empty {
  color: var(--text-3);
  font-size: 9px;
}
.sub-questions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 6px;
  color: var(--text-3);
  font-size: 9px;
}
.sub-questions code {
  padding: 2px 6px;
  border-radius: 4px;
  background: rgba(148, 163, 184, 0.06);
  color: var(--text-2);
  font: 9px 'Consolas', monospace;
}
.recommended-questions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
}
.recommended-questions > span {
  color: var(--text-3);
  font-size: 9px;
}
.recommended-questions button {
  padding: 5px 8px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: rgba(148, 163, 184, 0.035);
  color: var(--text-2);
  font-size: 9.5px;
  text-align: left;
  cursor: pointer;
}
.recommended-questions button:hover:not(:disabled) {
  color: var(--primary);
  border-color: var(--border-strong);
  background: rgba(34, 211, 238, 0.05);
}
.recommended-questions button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.sources-enter-active,
.sources-leave-active {
  transition: opacity 0.18s, transform 0.18s;
}
.sources-enter-from,
.sources-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

.modal-mask {
  position: fixed;
  inset: 0;
  z-index: 130;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(3, 6, 14, 0.72);
  backdrop-filter: blur(5px);
}
.modal {
  width: min(410px, 100%);
  padding: 22px;
  border-radius: 16px;
}
.modal h3 {
  margin-bottom: 14px;
  font-size: 16px;
}
.modal p {
  color: var(--text-2);
  font-size: 11.5px;
  line-height: 1.7;
}
.modal .tech-input {
  height: 40px;
  padding-left: 12px;
}
.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 18px;
}
.btn-ghost,
.btn-danger {
  height: 38px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: transparent;
  color: var(--text-2);
  font-size: 11px;
  cursor: pointer;
}
.btn-danger {
  border-color: rgba(248, 113, 113, 0.25);
  color: #fecaca;
  background: rgba(127, 29, 29, 0.14);
}
.btn-danger:disabled {
  opacity: 0.5;
}
.modal-error {
  margin-top: 9px;
  color: var(--danger) !important;
  font-size: 10.5px !important;
}
.btn-primary.small {
  height: 38px;
  padding: 0 15px;
  font-size: 11px;
}
.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.18s;
}
.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}

.composer {
  position: relative;
  z-index: 2;
  padding: 12px clamp(20px, 5vw, 74px) 13px;
  border-top: 1px solid var(--border);
  background: rgba(7, 12, 24, 0.78);
  backdrop-filter: blur(12px);
}
.composer-box {
  max-width: 920px;
  min-height: 54px;
  margin: 0 auto;
  display: flex;
  align-items: flex-end;
  gap: 12px;
  padding: 10px 10px 10px 16px;
  border: 1px solid var(--border);
  border-radius: 15px;
  background: rgba(6, 10, 20, 0.68);
  transition: border-color 0.22s, box-shadow 0.22s;
}
.composer-box:focus-within {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 3px rgba(34, 211, 238, 0.08), var(--glow-soft);
}
.question-input {
  flex: 1;
  min-height: 30px;
  max-height: 140px;
  resize: none;
  border: none;
  background: transparent;
  color: var(--text-1);
  font: inherit;
  font-size: 13.5px;
  line-height: 1.65;
  outline: none;
  padding: 4px 0;
}
.question-input::placeholder {
  color: var(--text-3);
}
.question-input:disabled {
  cursor: not-allowed;
}
.send-btn {
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 10px;
  background: var(--gradient-primary);
  color: #fff;
  cursor: pointer;
  box-shadow: 0 4px 16px rgba(34, 211, 238, 0.28);
  transition: 0.2s;
}
.send-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  filter: brightness(1.08);
  box-shadow: 0 6px 22px rgba(34, 211, 238, 0.4);
}
.send-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
  box-shadow: none;
}
.send-loading {
  width: 15px;
  height: 15px;
  border: 2px solid rgba(255, 255, 255, 0.35);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}
.composer-foot {
  max-width: 920px;
  margin: 7px auto 0;
  display: flex;
  justify-content: space-between;
  gap: 12px;
  color: var(--text-3);
  font-size: 10px;
}
.mono {
  font-family: 'Consolas', 'JetBrains Mono', monospace;
}

@media (max-width: 900px) {
  .qa-workspace {
    grid-template-columns: 1fr;
  }
  .qa-workspace:not(.history-hidden) .history-panel {
    max-height: 310px;
  }
  .chat-shell {
    min-height: 570px;
  }
  .suggestions {
    grid-template-columns: 1fr;
  }
  .suggestion-card {
    min-height: 52px;
  }
  .message-main {
    width: calc(100% - 46px);
  }
  .kb-meta {
    display: none;
  }
}

@media (max-width: 680px) {
  .qa-page {
    height: auto;
    min-height: calc(100vh - var(--topbar-h) - 48px);
  }
  .page-head {
    align-items: flex-start;
  }
  .page-head p {
    max-width: 270px;
  }
  .header-actions {
    flex-direction: column;
    align-items: stretch;
  }
  .chat-shell {
    min-height: 620px;
  }
  .chat-toolbar {
    align-items: flex-start;
    flex-direction: column;
    gap: 8px;
  }
  .kb-selector {
    width: 100%;
  }
  .kb-select {
    flex: 1;
    min-width: 0;
  }
  .chat-scroll {
    padding: 20px 14px;
  }
  .welcome h3 {
    font-size: 20px;
  }
  .pipeline i {
    display: none;
  }
  .composer {
    padding-inline: 12px;
  }
  .composer-foot span:first-child {
    display: none;
  }
  .composer-foot {
    justify-content: flex-end;
  }
}
</style>
