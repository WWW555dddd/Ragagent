package org.example.testrag.qa.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.qa.controller.request.QaConversationRenameRequest;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaConversationVO;
import org.example.testrag.qa.service.QaConversationService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 持久化问答会话管理。
 */
@RestController
@RequestMapping("/qa/conversations")
@RequiredArgsConstructor
public class QaConversationController {

    private final QaConversationService conversationService;

    @GetMapping
    public Result<IPage<QaConversationVO>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword) {
        return Results.success(conversationService.page(current, size, keyword));
    }

    @GetMapping("/{id}")
    public Result<QaConversationDetailVO> detail(@PathVariable String id) {
        return Results.success(conversationService.detail(id));
    }

    @PutMapping("/{id}")
    public Result<Void> rename(@PathVariable String id,
                               @RequestBody QaConversationRenameRequest request) {
        conversationService.rename(id, request == null ? null : request.getTitle());
        return Results.success();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        conversationService.delete(id);
        return Results.success();
    }
}
