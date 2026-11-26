<script setup>
import { computed, ref } from 'vue'
import KnowledgeBaseView from '@/views/KnowledgeBaseView.vue'
import KnowledgeDocumentsView from '@/views/KnowledgeDocumentsView.vue'
import KnowledgeChunksView from '@/views/KnowledgeChunksView.vue'

/* 视图栈：知识库 → 文档 → Chunk，栈顶为当前视图 */
const stack = ref([{ name: 'kb' }])

const current = computed(() => stack.value[stack.value.length - 1])

/* 下钻到文档管理（keyword 来自全局搜索跳转，可选） */
function openDocs({ kbId, kbName, keyword }) {
  stack.value.push({ name: 'docs', kbId, kbName, keyword: keyword || '' })
}

/* 下钻到 Chunk 管理 */
function openChunks({ docId, docName }) {
  stack.value.push({ name: 'chunks', docId, docName })
}

/* 返回上一层 */
function back() {
  if (stack.value.length > 1) stack.value.pop()
}
</script>

<template>
  <KnowledgeBaseView
    v-if="current.name === 'kb'"
    @open-docs="openDocs"
  />
  <KnowledgeDocumentsView
    v-else-if="current.name === 'docs'"
    :key="`docs-${current.kbId}`"
    :kb-id="current.kbId"
    :kb-name="current.kbName"
    :initial-keyword="current.keyword"
    @back="back"
    @open-chunks="openChunks"
    @open-docs="openDocs"
  />
  <KnowledgeChunksView
    v-else-if="current.name === 'chunks'"
    :key="`chunks-${current.docId}`"
    :doc-id="current.docId"
    :doc-name="current.docName"
    @back="back"
  />
</template>
