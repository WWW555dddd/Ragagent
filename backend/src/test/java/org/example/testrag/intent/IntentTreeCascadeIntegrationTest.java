package org.example.testrag.intent;

import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.intent.controller.request.IntentNodeCreateRequest;
import org.example.testrag.intent.service.IntentTreeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class IntentTreeCascadeIntegrationTest {

    @Autowired
    private IntentTreeService intentTreeService;

    @Test
    void shouldRejectInvalidHierarchyAndCascadeDeleteSubtree() {
        String suffix = String.valueOf(System.nanoTime());
        String rootCode = "test-domain-" + suffix;
        String categoryCode = "test-category-" + suffix;
        String topicCode = "test-topic-" + suffix;

        String rootId = intentTreeService.createNode(IntentNodeCreateRequest.builder()
                .intentCode(rootCode)
                .name("测试领域")
                .level(0)
                .kind(0)
                .enabled(1)
                .build());

        assertThatThrownBy(() -> intentTreeService.createNode(IntentNodeCreateRequest.builder()
                .intentCode("test-invalid-" + suffix)
                .name("错误层级")
                .level(2)
                .parentCode(rootCode)
                .kind(1)
                .enabled(1)
                .build()))
                .isInstanceOf(ClientException.class)
                .hasMessageContaining("层级关系不合法");

        String categoryId = intentTreeService.createNode(IntentNodeCreateRequest.builder()
                .intentCode(categoryCode)
                .name("测试分类")
                .level(1)
                .parentCode(rootCode)
                .kind(0)
                .enabled(1)
                .build());
        String topicId = intentTreeService.createNode(IntentNodeCreateRequest.builder()
                .intentCode(topicCode)
                .name("测试主题")
                .level(2)
                .parentCode(categoryCode)
                .kind(1)
                .enabled(1)
                .build());

        intentTreeService.batchDisableNodes(List.of(categoryId));
        assertThat(intentTreeService.getById(rootId).getEnabled()).isEqualTo(1);
        assertThat(intentTreeService.getById(categoryId).getEnabled()).isZero();
        assertThat(intentTreeService.getById(topicId).getEnabled()).isZero();

        intentTreeService.batchEnableNodes(List.of(topicId));
        assertThat(intentTreeService.getById(rootId).getEnabled()).isEqualTo(1);
        assertThat(intentTreeService.getById(categoryId).getEnabled()).isEqualTo(1);
        assertThat(intentTreeService.getById(topicId).getEnabled()).isEqualTo(1);

        intentTreeService.deleteNode(rootId);

        assertThat(intentTreeService.getById(rootId)).isNull();
        assertThat(intentTreeService.getById(categoryId)).isNull();
        assertThat(intentTreeService.getById(topicId)).isNull();
    }
}
