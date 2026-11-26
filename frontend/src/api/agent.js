import request from './request'

/**
 * 查询智能体列表（附带当前执行架构与生效槽位总数）
 * @returns {Promise<{ mode: string, effectiveSlotTotal: number, agents: Array }>}
 */
export function getAgentListApi() {
  return request.get('/agents')
}

/**
 * 创建智能体
 * @param {{ name: string, description?: string, avatar?: string }} data
 * @returns {Promise<string>} 新建记录 id
 */
export function createAgentApi(data) {
  return request.post('/agents', data)
}

/**
 * 更新智能体（name 传 null 表示不改名；description/avatar 始终覆盖，null 表示清空）
 * @param {string} id 智能体 id
 * @param {{ name?: string|null, description?: string|null, avatar?: string|null }} data
 */
export function updateAgentApi(id, data) {
  return request.put(`/agents/${id}`, data)
}

/**
 * 删除智能体（内置保护 + 激活中保护 + 级联清理提示词）
 * @param {string} id 智能体 id
 */
export function deleteAgentApi(id) {
  return request.delete(`/agents/${id}`)
}

/**
 * 激活智能体（全局唯一生效态管理）
 * @param {string} id 智能体 id
 */
export function activateAgentApi(id) {
  return request.post(`/agents/${id}/activate`)
}

/**
 * 查询某智能体的全部槽位配置（含元数据 + 生效判定）
 * @param {string} id 智能体 id
 * @returns {Promise<{ agentId: string, agentName: string, builtin: boolean, defaultAgentName: string, mode: string, slots: Array }>}
 */
export function loadPromptsApi(id) {
  return request.get(`/agents/${id}/prompts`)
}

/**
 * 保存单个槽位提示词（内容留空即恢复回落内置智能体）
 * @param {string} id 智能体 id
 * @param {string} slotKey 槽位枚举名
 * @param {{ content?: string }} data
 */
export function savePromptApi(id, slotKey, data) {
  return request.put(`/agents/${id}/prompts/${slotKey}`, data)
}

/**
 * 查询内置智能体某槽位的默认内容（全局端点）
 * @param {string} slotKey 槽位枚举名
 * @returns {Promise<string>}
 */
export function defaultPromptApi(slotKey) {
  return request.get(`/agents/prompt-slots/${slotKey}/default`)
}
