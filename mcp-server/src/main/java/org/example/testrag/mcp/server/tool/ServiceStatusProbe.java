package org.example.testrag.mcp.server.tool;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 以 TCP 连通性检查本机核心服务状态。
 */
@Service
public class ServiceStatusProbe {

    private final Map<String, Target> targets = new LinkedHashMap<>();

    public ServiceStatusProbe() {
        register("backend", "后端服务", 8090);
        register("postgres", "PostgreSQL", intEnv("MCP_DB_PORT", 5433));
        register("redis", "Redis", intEnv("MCP_REDIS_PORT", 6379));
        register("rocketmq", "RocketMQ", intEnv("MCP_ROCKETMQ_PORT", 9876));
        register("lightrag", "LightRAG", intEnv("MCP_LIGHTRAG_PORT", 9621));
        register("storage", "对象存储", intEnv("MCP_STORAGE_PORT", 9100));
        register("mcp-server", "MCP Server", intEnv("MCP_SERVER_PORT", 9099));
    }

    public String check(String serviceName, String environment) {
        String env = environment == null || environment.isBlank() ? "local" : environment.trim();
        List<Target> selected;
        if (serviceName == null || serviceName.isBlank()
                || "all".equalsIgnoreCase(serviceName)
                || "全部".equals(serviceName)) {
            selected = List.copyOf(targets.values());
        } else {
            String key = normalize(serviceName);
            Target target = targets.get(key);
            if (target == null) {
                return "未找到服务：" + serviceName + "\n支持的服务："
                        + targets.values().stream()
                        .map(item -> item.name + "(" + item.key + ")")
                        .reduce((left, right) -> left + "、" + right)
                        .orElse("");
            }
            selected = List.of(target);
        }

        StringBuilder builder = new StringBuilder();
        builder.append("服务状态\n")
                .append("环境：").append(env).append('\n')
                .append("检查时间：")
                .append(OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .append("\n\n");
        int up = 0;
        for (Target target : selected) {
            long start = System.currentTimeMillis();
            boolean healthy = ping(target.host, target.port);
            long elapsed = System.currentTimeMillis() - start;
            if (healthy) {
                up++;
            }
            builder.append("- ")
                    .append(target.name)
                    .append("（").append(target.key).append("）: ")
                    .append(healthy ? "UP" : "DOWN")
                    .append(" · ").append(target.host).append(':').append(target.port)
                    .append(" · ").append(elapsed).append("ms\n");
        }
        builder.append("\n汇总：").append(up).append('/')
                .append(selected.size()).append(" 个服务可达");
        return builder.toString();
    }

    private void register(String key, String name, int port) {
        targets.put(key, new Target(key, name, host(), port));
    }

    private String host() {
        String value = System.getenv("MCP_SERVICE_HOST");
        return value == null || value.isBlank() ? "127.0.0.1" : value.trim();
    }

    private int intEnv(String name, int fallback) {
        try {
            String value = System.getenv(name);
            return value == null || value.isBlank()
                    ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private boolean ping(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 700);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private String normalize(String value) {
        String text = value.trim().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "知识库", "知识库服务", "rag", "knowledge-base" -> "lightrag";
            case "数据库", "db", "postgresql" -> "postgres";
            case "消息队列", "mq" -> "rocketmq";
            case "对象存储", "rustfs", "s3", "minio" -> "storage";
            case "mcp", "mcpserver", "mcp服务" -> "mcp-server";
            default -> text;
        };
    }

    private record Target(String key, String name, String host, int port) {
    }
}
