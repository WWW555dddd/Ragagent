import request from './request'

/**
 * 查询完整意图树。
 *
 * @returns {Promise<Array>} DOMAIN/CATEGORY/TOPIC 嵌套树
 */
export function getIntentTreeApi() {
  return request.get('/intent-tree/trees')
}

/**
 * 新增意图节点。
 *
 * @param {Object} data
 * @returns {Promise<string>} 新节点 ID
 */
export function createIntentNodeApi(data) {
  return request.post('/intent-tree', data)
}

/**
 * 更新意图节点。
 *
 * @param {string} id
 * @param {Object} data
 */
export function updateIntentNodeApi(id, data) {
  return request.put(`/intent-tree/${id}`, data)
}

/**
 * 删除节点及其全部后代。
 *
 * @param {string} id
 */
export function deleteIntentNodeApi(id) {
  return request.delete(`/intent-tree/${id}`)
}

/**
 * 批量启用节点。
 *
 * @param {string[]} ids
 */
export function enableIntentNodesApi(ids) {
  return request.post('/intent-tree/batch/enable', { ids })
}

/**
 * 批量停用节点；后端会级联停用全部后代。
 *
 * @param {string[]} ids
 */
export function disableIntentNodesApi(ids) {
  return request.post('/intent-tree/batch/disable', { ids })
}

/**
 * 批量删除节点；后端会级联删除全部后代。
 *
 * @param {string[]} ids
 */
export function deleteIntentNodesApi(ids) {
  return request.post('/intent-tree/batch/delete', { ids })
}
