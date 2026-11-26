import request from './request'

/**
 * 分页查询 Chunk 列表
 * @param {string} docId 文档 ID
 * @param {{ current?: number, size?: number, enabled?: number }} params enabled：1 启用 / 0 禁用，不传查全部
 */
export function getKnowledgeChunksApi(docId, params) {
  return request.get(`/knowledge-base/docs/${docId}/chunks`, { params })
}

/**
 * 新增 Chunk
 * @param {string} docId
 * @param {{ content: string, index?: number }} data
 * @returns {Promise<object>} KnowledgeChunkVO
 */
export function createKnowledgeChunkApi(docId, data) {
  return request.post(`/knowledge-base/docs/${docId}/chunks`, data)
}

/**
 * 更新 Chunk 内容
 * @param {string} docId
 * @param {string} chunkId
 * @param {{ content: string }} data
 */
export function updateKnowledgeChunkApi(docId, chunkId, data) {
  return request.put(`/knowledge-base/docs/${docId}/chunks/${chunkId}`, data)
}

/**
 * 删除 Chunk
 * @param {string} docId
 * @param {string} chunkId
 */
export function deleteKnowledgeChunkApi(docId, chunkId) {
  return request.delete(`/knowledge-base/docs/${docId}/chunks/${chunkId}`)
}

/**
 * 启用 / 禁用单条 Chunk
 * @param {string} docId
 * @param {string} chunkId
 * @param {boolean} value
 */
export function enableKnowledgeChunkApi(docId, chunkId, value) {
  return request.patch(`/knowledge-base/docs/${docId}/chunks/${chunkId}/enable`, null, { params: { value } })
}

/**
 * 批量启用 / 禁用 Chunk（chunkIds 为空时操作文档下全部 Chunk）
 * @param {string} docId
 * @param {Array<string>} chunkIds
 * @param {boolean} value
 */
export function batchEnableKnowledgeChunksApi(docId, chunkIds, value) {
  return request.patch(
    `/knowledge-base/docs/${docId}/chunks/batch-enable`,
    { chunkIds: chunkIds && chunkIds.length ? chunkIds : null },
    { params: { value } },
  )
}
