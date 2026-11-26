import request from './request'

/**
 * 获取摄取配置表单 schema（上传 / 编辑弹窗动态渲染档位与块预算字段）
 * @returns {Promise<{ parseProfileLabel: string, parseProfiles: Array<{value,label,hint}>, parseProfileExtensions: Array<string>, budgetFields: Array<{key,label,defaultValue,min,max,recommendedMin,recommendedMax,hint,detail}>, wholeDocumentSentinel: number }>}
 */
export function getIngestionSpecSchemaApi() {
  return request.get('/knowledge-base/docs/ingestion-spec-schema')
}

/**
 * 分页查询文档列表（支持状态 / 关键字过滤）
 * @param {string} kbId 知识库 ID
 * @param {{ current?: number, size?: number, status?: string, keyword?: string }} params
 */
export function getKnowledgeDocumentsApi(kbId, params) {
  return request.get(`/knowledge-base/${kbId}/docs`, { params })
}

/**
 * 上传文档（multipart/form-data）：文件 + sourceType=file + processMode + ingestionSpec(JSON)
 * @param {string} kbId 知识库 ID
 * @param {FormData} formData
 * @returns {Promise<object>} KnowledgeDocumentVO
 */
export function uploadKnowledgeDocumentApi(kbId, formData) {
  return request.post(`/knowledge-base/${kbId}/docs/upload`, formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000,
  })
}

/**
 * 查询文档详情
 * @param {string} docId
 * @returns {Promise<object>} KnowledgeDocumentVO
 */
export function getKnowledgeDocumentByIdApi(docId) {
  return request.get(`/knowledge-base/docs/${docId}`)
}

/**
 * 更新文档信息（选择性更新：null 字段保持原值）
 * @param {string} docId
 * @param {{ docName: string, processMode?: string, ingestionSpec?: string }} data
 */
export function updateKnowledgeDocumentApi(docId, data) {
  return request.put(`/knowledge-base/docs/${docId}`, data)
}

/**
 * 删除文档（逻辑删除，同步清理向量 chunk）
 * @param {string} docId
 */
export function deleteKnowledgeDocumentApi(docId) {
  return request.delete(`/knowledge-base/docs/${docId}`)
}

/**
 * 启用 / 禁用文档
 * @param {string} docId
 * @param {boolean} value
 */
export function enableKnowledgeDocumentApi(docId, value) {
  return request.patch(`/knowledge-base/docs/${docId}/enable`, null, { params: { value } })
}

/**
 * 开始分块：发 MQ 后立即返回，状态由消费侧异步推进
 * @param {string} docId
 */
export function startChunkApi(docId) {
  return request.post(`/knowledge-base/docs/${docId}/chunk`)
}

/**
 * 全局搜索文档（检索建议，最多返回 20 条）
 * @param {{ keyword?: string, limit?: number }} params
 * @returns {Promise<Array<{ id, kbId, docName, kbName }>>}
 */
export function searchKnowledgeDocumentsApi(params) {
  return request.get('/knowledge-base/docs/search', { params })
}

/**
 * 分页查询文档分块日志
 * @param {string} docId
 * @param {{ current?: number, size?: number }} params
 */
export function getChunkLogsApi(docId, params) {
  return request.get(`/knowledge-base/docs/${docId}/chunk-logs`, { params })
}

/**
 * 预览 Markdown 文档内容（纯文本）
 * @param {string} docId
 * @returns {Promise<string>}
 */
export function previewKnowledgeDocumentApi(docId) {
  return request.get(`/knowledge-base/docs/${docId}/preview`)
}

/**
 * 获取文档源文件（流式，返回 Blob，type 随后端 Content-Type）
 * @param {string} docId
 * @returns {Promise<Blob>}
 */
export function fetchKnowledgeDocumentFileApi(docId) {
  return request.get(`/knowledge-base/docs/${docId}/file`, {
    responseType: 'blob',
    timeout: 120000,
  })
}
