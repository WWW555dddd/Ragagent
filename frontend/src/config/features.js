/**
 * 前端功能开关。
 * 默认关闭知识图谱，避免演示环境展示未部署的入口。
 */
export const featureFlags = Object.freeze({
  knowledgeGraph: import.meta.env.VITE_KNOWLEDGE_GRAPH_ENABLED === 'true',
})
