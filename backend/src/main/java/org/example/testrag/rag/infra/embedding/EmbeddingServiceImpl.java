package org.example.testrag.rag.infra.embedding;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiEmbeddingProperties;
import org.example.testrag.config.AiProviderProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 向量化服务实现：modelId → 候选 → 提供方凭证 → 派发客户端
 * <p>
 * 等价于蓝本 {@code RoutingEmbeddingService} 的「解析 + 派发」内核，但**不引入** ragent 的档位/健康/故障转移骨架
 * （见 §2 D5）：testrag 当前仅单候选、无在线 chat 场景，故只保留强校验与顺序对齐语义
 */
@Slf4j
@Service
public class EmbeddingServiceImpl implements EmbeddingService {

    private final AiEmbeddingProperties embeddingProperties;
    private final AiProviderProperties providerProperties;
    private final Map<String, EmbeddingClient> clientsByProvider;

    public EmbeddingServiceImpl(AiEmbeddingProperties embeddingProperties,
                               AiProviderProperties providerProperties,
                               List<EmbeddingClient> clients) {
        this.embeddingProperties = embeddingProperties;
        this.providerProperties = providerProperties;
        this.clientsByProvider = clients.stream()
                .collect(Collectors.toMap(EmbeddingClient::provider, Function.identity()));
    }

    @Override
    public List<Float> embed(String text) {
        AiEmbeddingProperties.Candidate candidate = resolveDefaultCandidate();
        return resolveClient(candidate).embed(text, candidate, resolveProvider(candidate));
    }

    @Override
    public List<Float> embed(String text, String modelId) {
        AiEmbeddingProperties.Candidate candidate = resolveCandidate(modelId);
        return resolveClient(candidate).embed(text, candidate, resolveProvider(candidate));
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts) {
        AiEmbeddingProperties.Candidate candidate = resolveDefaultCandidate();
        return resolveClient(candidate).embedBatch(texts, candidate, resolveProvider(candidate));
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts, String modelId) {
        AiEmbeddingProperties.Candidate candidate = resolveCandidate(modelId);
        return resolveClient(candidate).embedBatch(texts, candidate, resolveProvider(candidate));
    }

    @Override
    public int dimension() {
        Integer dim = resolveDefaultCandidate().getDimension();
        return dim == null ? 0 : dim;
    }

    /**
     * 默认候选：优先 {@code ai.embedding.default-model}，未配置则取 priority 最小者
     */
    private AiEmbeddingProperties.Candidate resolveDefaultCandidate() {
        List<AiEmbeddingProperties.Candidate> candidates = requireCandidates();
        String defaultModel = embeddingProperties.getDefaultModel();
        if (StringUtils.hasText(defaultModel)) {
            return candidates.stream()
                    .filter(c -> defaultModel.equals(c.getId()))
                    .findFirst()
                    .orElseThrow(() -> new ServiceException("默认嵌入模型未在候选列表登记: " + defaultModel));
        }
        return candidates.stream()
                .min(Comparator.comparing(AiEmbeddingProperties.Candidate::getPriority,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> new ServiceException("嵌入模型候选列表为空"));
    }

    /**
     * 强约束解析：modelId 必填且必须已登记，禁止回落到默认模型
     */
    private AiEmbeddingProperties.Candidate resolveCandidate(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            throw new ServiceException("嵌入模型 ID 不能为空");
        }
        return requireCandidates().stream()
                .filter(c -> modelId.equals(c.getId()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("嵌入模型不可用: " + modelId));
    }

    private List<AiEmbeddingProperties.Candidate> requireCandidates() {
        List<AiEmbeddingProperties.Candidate> candidates = embeddingProperties.getCandidates();
        if (candidates == null || candidates.isEmpty()) {
            throw new ServiceException("未配置任何嵌入模型（ai.embedding.candidates）");
        }
        return candidates;
    }

    private EmbeddingClient resolveClient(AiEmbeddingProperties.Candidate candidate) {
        EmbeddingClient client = clientsByProvider.get(candidate.getProvider());
        if (client == null) {
            throw new ServiceException("嵌入模型提供方无对应客户端: " + candidate.getProvider());
        }
        return client;
    }

    /**
     * 提供方凭证解析：当前仅接入 siliconflow，按提供方 id 取 {@code ai.providers.*} 凭证
     */
    private AiProviderProperties.Provider resolveProvider(AiEmbeddingProperties.Candidate candidate) {
        String providerId = candidate.getProvider();
        if (!StringUtils.hasText(providerId)) {
            throw new ServiceException("嵌入模型未配置提供方: " + candidate.getId());
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null) {
            throw new ServiceException("嵌入模型提供方凭证缺失: " + providerId
                    + "（ai.providers." + providerId + "）");
        }
        return provider;
    }
}
