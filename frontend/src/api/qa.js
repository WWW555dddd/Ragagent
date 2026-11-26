import request from './request'

/**
 * 发起一次基础知识库问答。
 * 完整链路包含 Embedding、pgvector、BM25、知识图谱、RRF、cross-encoder 和 LLM，
 * 因此单独使用更长的超时时间。
 *
 * @param {{ collectionName: string, question: string, systemPrompt?: string }} data
 * @returns {Promise<{ answer: string, references: Array, trace: object }>}
 */
export function askQuestionApi(data) {
  return request.post('/qa/ask', data, { timeout: 180000 })
}

/**
 * 分页查询当前用户的持久化对话。
 *
 * @param {{ current?: number, size?: number, keyword?: string }} params
 */
export function getQaConversationsApi(params) {
  return request.get('/qa/conversations', { params })
}

/**
 * 查询对话详情与全部消息。
 *
 * @param {string} id
 */
export function getQaConversationDetailApi(id) {
  return request.get(`/qa/conversations/${id}`)
}

/**
 * 重命名对话。
 *
 * @param {string} id
 * @param {string} title
 */
export function renameQaConversationApi(id, title) {
  return request.put(`/qa/conversations/${id}`, { title })
}

/**
 * 删除对话及全部消息。
 *
 * @param {string} id
 */
export function deleteQaConversationApi(id) {
  return request.delete(`/qa/conversations/${id}`)
}

/**
 * 本轮回答完成后独立生成推荐追问。
 *
 * @param {{ conversationId: string, count?: number }} data
 * @returns {Promise<string[]>}
 */
export function getQaRecommendationsApi(data) {
  return request.post('/qa/recommendations', data, { timeout: 120000 })
}
