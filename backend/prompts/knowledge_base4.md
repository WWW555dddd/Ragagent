# 功能10 · 文档更新（update）纯净版提示词 
 ## 范围 
 - 沿用上版不变 ：`DocumentStatus` /`ProcessMode` /`SourceType` 三个枚举、`KnowledgeDocumentUpdateRequest` 、`IngestionSpecCodec` （上一步已落地） 
 - 本版重写 ：`KnowledgeDocumentService.update` 签名 +`KnowledgeDocumentServiceImpl.update` 实现 + Controller PUT 端点 
 - 彻底不含 ：`@LogRecord` 注解、`bizChangeLogContext` before/after 快照、mzt-biz-log 依赖（永久不引入，非 TODO） 
 ## 依赖就绪情况（已剔除 bizlog） 
 依赖 状态 `IngestionSpecCodec` /`DocumentStatus` /`ProcessMode` ✅ 已落地 `UserContext.getUsername()` /`documentMapper` /`ClientException` ✅ testrag 已有 `ingestionPipelineService` （PIPELINE 分支） ⏭️ 数据通道模块未就绪，桩抛异常 `CronScheduleHelper` /`scheduleService` （URL 定时拉取分支） ⏭️ 调度模块（阶段6.6）后置 
 
 ## 文件 1：Service 接口追加方法签名 
 `knowledge/service/KnowledgeDocumentService.java` 追加： 
 
 Java 
 
 1 
 2 
 3 
 4 
 5 
 6 
 7 
 
 `    /** 
      * 更新文档信息（选择性更新：null 字段保持原值） 
      * 
      * @param docId        文档 ID 
      * @param requestParam 更新请求参数 
      */ 
     void update(String docId, KnowledgeDocumentUpdateRequest requestParam);` 
 
 补 import：`import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUpdateRequest;` 
 
 ## 文件 2：ServiceImpl 追加 update 方法（纯净版，无任何变更审计痕迹） 
 `KnowledgeDocumentServiceImpl` 注入`IngestionSpecCodec` ： 
 
 Java 
 
 1 
 2 
 
 `private final KnowledgeDocumentMapper documentMapper; 
 private final IngestionSpecCodec ingestionSpecCodec;` 
 
 update 方法： 
 
 Java 
 
 1 
 2 
 3 
 4 
 5 
 6 
 7 
 8 
 9 
 10 
 11 
 12 
 13 
 14 
 15 
 16 
 17 
 18 
 19 
 20 
 21 
 22 
 23 
 24 
 25 
 26 
 27 
 28 
 29 
 30 
 31 
 32 
 33 
 34 
 35 
 36 
 37 
 38 
 39 
 40 
 41 
 42 
 43 
 
 `    @Override 
     @Transactional(rollbackFor = Exception.class) 
     public void update(String docId, KnowledgeDocumentUpdateRequest requestParam) { 
         KnowledgeDocumentDO documentDO = documentMapper.selectById(docId); 
         if (documentDO == null) { 
             throw new ClientException("文档不存在"); 
         } 
 
         // 状态守卫：分块运行中禁止修改，避免与异步分块链路竞态改坏状态机 
         if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) { 
             throw new ClientException("文档正在分块中，无法修改"); 
         } 
 
         // docName 必填校验 
         String docName = requestParam == null ? null : requestParam.getDocName(); 
         if (!StringUtils.hasText(docName)) { 
             throw new ClientException("文档名称不能为空"); 
         } 
 
         LambdaUpdateWrapper<KnowledgeDocumentDO> updateWrapper = Wrappers.lambdaUpdate(KnowledgeDocumentDO.class) 
                 .eq(KnowledgeDocumentDO::getId, documentDO.getId()) 
                 .set(KnowledgeDocumentDO::getDocName, docName.trim()) 
                 .set(KnowledgeDocumentDO::getUpdatedBy, UserContext.getUsername()); 
 
         // 处理模式切换（传了 processMode 才动） 
         if (StringUtils.hasText(requestParam.getProcessMode())) { 
             ProcessMode processMode = ProcessMode.normalize(requestParam.getProcessMode()); 
             updateWrapper.set(KnowledgeDocumentDO::getProcessMode, processMode.getValue()); 
 
             if (ProcessMode.CHUNK == processMode) { 
                 // CHUNK：ingestionSpec 经 codec 校验归一化后落库；pipelineId 清空 
                 String spec = ingestionSpecCodec.normalize(requestParam.getIngestionSpec()); 
                 // setSql + {0} 占位做参数绑定（防 SQL 注入），CAST AS jsonb 把 text 转 jsonb 列 
                 updateWrapper.setSql("ingestion_spec = CAST({0} AS jsonb)", spec); 
                 updateWrapper.set(KnowledgeDocumentDO::getPipelineId, null); 
             } else { 
                 // PIPELINE：数据通道模块未就绪 
                 throw new ClientException("Pipeline 模式暂未实现，数据通道模块未就绪"); 
             } 
         } 
 
         documentMapper.update(updateWrapper); 
     }` 
 
 补 import： 
 
 Java 
 
 1 
 2 
 3 
 4 
 5 
 6 
 7 
 
 `import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper; 
 import com.baomidou.mybatisplus.core.toolkit.Wrappers; 
 import org.example.testrag.common.context.UserContext; 
 import org.example.testrag.knowledge.enums.DocumentStatus; 
 import org.example.testrag.knowledge.enums.ProcessMode; 
 import org.springframework.transaction.annotation.Transactional; 
 import org.springframework.util.StringUtils;` 
 
 ## 文件 3：Controller 追加 PUT 端点 
 `KnowledgeDocumentController` 追加： 
 
 Java 
 
 1 
 2 
 3 
 4 
 5 
 6 
 7 
 8 
 9 
 
 `    /** 
      * 更新文档信息（选择性更新：null 字段保持原值） 
      */ 
     @PutMapping("/knowledge-base/docs/{docId}") 
     public Result<Void> update(@PathVariable String docId, 
                                @RequestBody KnowledgeDocumentUpdateRequest requestParam) { 
         documentService.update(docId, requestParam); 
         return Results.success(null); 
     }` 
 
 补 import：`PutMapping` 、`RequestBody` 、`KnowledgeDocumentUpdateRequest` 。 
 
 ## 关键技术点 
 1. 选择性更新 ：`LambdaUpdateWrapper` + 字段非空判断后`.set()` ，禁止`updateById(整个DO)` ——避免 null 覆盖旧值（与 testrag 映射规则模块约定一致） 
 2. 状态守卫 ：`RUNNING` 命中即抛"分块中无法修改"——防止 update 与异步分块链路竞态 
 3. ingestionSpec 归一化落库 ：`ingestionSpecCodec.normalize()` 校验+哨兵翻译+规整化，越界直接抛`ClientException` ；`setSql("ingestion_spec = CAST({0} AS jsonb)", spec)` 用`{0}` 占位参数绑定防注入，`CAST AS jsonb` 把 text 转 JSONB 列。不能用`.set(ingestionSpec, spec)` ——DO 字段是 String+JsonbTypeHandler，走 setSql 直控最稳 
 4. processMode 互斥 ：CHUNK 清 pipelineId，两种模式配置列不并存 
 5. updatedBy ：`UserContext.getUsername()` 取当前登录用户写审计字段 
 6. `@Transactional(rollbackFor = Exception.class)` ：多列写入 + ingestionSpec 归一化可能抛异常，需事务回滚