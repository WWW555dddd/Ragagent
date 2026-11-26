package org.example.testrag.qa;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaConversationVO;
import org.example.testrag.qa.controller.vo.QaReferenceVO;
import org.example.testrag.qa.controller.vo.QaTraceVO;
import org.example.testrag.qa.service.QaConversationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class QaConversationIntegrationTest {

    @Autowired
    private QaConversationService conversationService;

    @BeforeEach
    void setUpUser() {
        UserContext.set(LoginUser.builder()
                .userId("qa-test-user")
                .username("tester")
                .build());
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void shouldPersistListDetailRenameAndDeleteConversation() {
        String conversationKey = "test-" + UUID.randomUUID();
        QaTraceVO trace = QaTraceVO.builder()
                .routeMode("KB")
                .selectedIntentCodes(List.of("mock-project-budget"))
                .build();
        QaReferenceVO reference = QaReferenceVO.builder()
                .chunkId("chunk-1")
                .docName("预算文档")
                .content("预算为45.13万元")
                .rerankScore(0.95)
                .build();

        conversationService.recordTurn(
                conversationKey,
                "江西人保项目预算多少？",
                "预算为45.13万元。[资料1]",
                List.of(reference),
                trace);

        IPage<QaConversationVO> page = conversationService.page(1, 10, "预算");
        assertThat(page.getRecords()).hasSize(1);
        QaConversationVO listItem = page.getRecords().get(0);
        assertThat(listItem.getMessageCount()).isEqualTo(2);

        QaConversationDetailVO detail = conversationService.detail(listItem.getId());
        assertThat(detail.getMessages()).hasSize(2);
        assertThat(detail.getMessages().get(1).getReferences()).hasSize(1);
        assertThat(detail.getMessages().get(1).getTrace().getRouteMode()).isEqualTo("KB");

        conversationService.rename(listItem.getId(), "江西人保预算整理");
        assertThat(conversationService.detail(listItem.getId()).getTitle())
                .isEqualTo("江西人保预算整理");

        conversationService.delete(listItem.getId());
        assertThatThrownBy(() -> conversationService.detail(listItem.getId()))
                .isInstanceOf(ClientException.class);
    }
}
