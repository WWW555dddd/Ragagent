import request from './request'

/**
 * 分页查询知识库列表（名称模糊匹配，按更新时间倒序，附带文档数量聚合）
 * @param {{ current?: number, size?: number, name?: string }} params
 * @returns {Promise<{ records: Array, total: number, size: number, current: number, pages: number }>}
 */
export function getKnowledgeBasesApi(params) {
  return request.get('/knowledge-base', { params })
}

/**
 * 查询单个知识库详情
 * @param {string} id 知识库 ID
 * @returns {Promise<{ id: string, name: string, embeddingModel: string, collectionName: string, createdBy: string, createTime: string, updateTime: string }>} KnowledgeBaseVO
 */
export function getKnowledgeBaseByIdApi(id) {
  return request.get(`/knowledge-base/${id}`)
}

/**
 * 查询系统可用的嵌入模型候选列表（创建知识库时下拉选择）
 * @returns {Promise<Array<{ id: string, provider: string, model: string, dimension: number, defaultModel: boolean }>>}
 */
export function getEmbeddingModelsApi() {
  return request.get('/knowledge-base/embedding-models')
}

/**
 * 创建知识库（名称 / Collection 名称重复时后端报错；embeddingModel 须取候选列表中的 id）
 * @param {{ name: string, embeddingModel: string, collectionName: string }} data
 * @returns {Promise<string>} 新建知识库 id
 */
export function createKnowledgeBaseApi(data) {
  return request.post('/knowledge-base', data)
}

/**
 * 重命名知识库（嵌入模型与 Collection 名称创建后不可修改）
 * @param {string} id 知识库 ID
 * @param {{ name: string }} data
 */
export function renameKnowledgeBaseApi(id, data) {
  return request.put(`/knowledge-base/${id}`, data)
}

/**
 * 删除知识库（存在文档时后端拒绝删除；本地软删后由 MQ 异步清理物理资源）
 * @param {string} id 知识库 ID
 */
export function deleteKnowledgeBaseApi(id) {
  return request.delete(`/knowledge-base/${id}`)
}
