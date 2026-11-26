import request from './request'

/**
 * 分页查询关键词映射
 * @param {{ current?: number, size?: number, keyword?: string }} params
 * @returns {Promise<{ records: Array, total: number, size: number, current: number, pages: number }>}
 */
export function getMappingsApi(params) {
  return request.get('/mappings', { params })
}

/**
 * 查询单条关键词映射详情
 * @param {string} id 记录主键
 * @returns {Promise<Object>} QueryTermMappingVO
 */
export function getMappingByIdApi(id) {
  return request.get(`/mappings/${id}`)
}

/**
 * 新增关键词映射
 * @param {{ sourceTerm: string, targetTerm: string, matchType?: number, priority?: number, enabled?: boolean, remark?: string }} data
 * @returns {Promise<string>} 新记录 id
 */
export function createMappingApi(data) {
  return request.post('/mappings', data)
}

/**
 * 部分更新关键词映射（null 字段不修改）
 * @param {string} id 记录主键
 * @param {Partial<{ sourceTerm: string, targetTerm: string, matchType: number, priority: number, enabled: boolean, remark: string }>} data
 */
export function updateMappingApi(id, data) {
  return request.put(`/mappings/${id}`, data)
}

/**
 * 删除关键词映射（后端逻辑删除）
 * @param {string} id 记录主键
 */
export function deleteMappingApi(id) {
  return request.delete(`/mappings/${id}`)
}
