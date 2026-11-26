import request from '@/api/request'

/**
 * 查询 LightRAG 知识图谱子图。
 */
export function getKnowledgeGraphApi(params) {
  return request.get('/knowledge-graph/graph', { params })
}

/**
 * 搜索图谱实体；keyword 为空时返回热门实体。
 */
export function getKnowledgeGraphEntitiesApi(params) {
  return request.get('/knowledge-graph/entities', { params })
}
