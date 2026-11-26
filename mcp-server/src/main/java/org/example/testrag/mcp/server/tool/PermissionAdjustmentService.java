package org.example.testrag.mcp.server.tool;

import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 本地权限调整服务。当前使用进程内状态，MCP Server 重启后重置。
 */
@Service
public class PermissionAdjustmentService {

    private final Map<String, Set<String>> permissions = new ConcurrentHashMap<>();

    public synchronized String adjust(String account,
                                      String system,
                                      String role,
                                      String permissionType,
                                      String operation) {
        String key = account.trim() + "|" + system.trim();
        Set<String> grants = permissions.computeIfAbsent(
                key, ignored -> ConcurrentHashMap.newKeySet());
        String grant = role.trim() + ":" + permissionType.trim();
        String action = operation == null || operation.isBlank() ? "grant" : operation.trim();
        String actionText;
        if ("query".equalsIgnoreCase(action)) {
            actionText = "查询";
        } else if ("revoke".equalsIgnoreCase(action)) {
            grants.remove(grant);
            actionText = "撤销";
        } else {
            grants.add(grant);
            actionText = "授予";
        }
        String current = grants.isEmpty()
                ? "无显式权限记录"
                : grants.stream().sorted().collect(Collectors.joining("、"));
        return """
                权限操作结果
                操作：%s
                账号：%s
                系统：%s
                角色：%s
                权限类型：%s
                当前权限：%s
                状态：成功
                生效时间：%s
                说明：当前为本地 MCP 服务的进程内权限状态，服务重启后会重置。
                """.formatted(
                actionText,
                account,
                system,
                role,
                permissionType,
                current,
                OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .strip();
    }
}
