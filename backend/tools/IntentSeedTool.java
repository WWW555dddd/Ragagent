import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地意图树数据检查与 SQL 种子执行工具。
 *
 * 用法：
 * java --class-path <postgresql.jar> IntentSeedTool.java
 * java --class-path <postgresql.jar> IntentSeedTool.java <seed.sql>
 * java --class-path <postgresql.jar> IntentSeedTool.java <seed.sql> --clear-intent-cache
 */
public class IntentSeedTool {

    private static final Path LOCAL_CONFIG =
            Path.of("src/main/resources/application-local.yml");

    public static void main(String[] args) throws Exception {
        Config config = loadConfig();
        String seedSql = null;
        boolean clearIntentCache = false;
        boolean inspectQaRedis = false;
        for (String arg : args) {
            if ("--clear-intent-cache".equals(arg)) {
                clearIntentCache = true;
            } else if ("--inspect-qa-redis".equals(arg)) {
                inspectQaRedis = true;
            } else {
                seedSql = arg;
            }
        }
        try (Connection connection = DriverManager.getConnection(
                config.url(), config.username(), config.password())) {
            if (seedSql != null) {
                String sql = Files.readString(Path.of(seedSql), StandardCharsets.UTF_8);
                try (Statement statement = connection.createStatement()) {
                    boolean hasResult = statement.execute(sql);
                    if (hasResult) {
                        printResults(statement.getResultSet());
                    }
                    while (!hasResult && statement.getUpdateCount() != -1) {
                        hasResult = statement.getMoreResults();
                        if (hasResult) {
                            printResults(statement.getResultSet());
                        }
                    }
                }
                System.out.println("SQL executed successfully");
            } else if (!inspectQaRedis) {
                inspect(connection);
            }
        }
        if (clearIntentCache) {
            clearIntentCache(config);
        }
        if (inspectQaRedis) {
            inspectQaRedis(config);
        }
    }

    private static void inspect(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            System.out.println("=== 意图统计 ===");
            printResults(statement.executeQuery("""
                    SELECT level,
                           kind,
                           COUNT(*) AS total,
                           COUNT(*) FILTER (WHERE enabled = 1) AS enabled_count,
                           COUNT(*) FILTER (WHERE enabled = 0) AS disabled_count
                      FROM t_intent_node
                     WHERE deleted = 0
                     GROUP BY level, kind
                     ORDER BY level, kind
                    """));

            System.out.println("=== 重复 intent_code ===");
            printResults(statement.executeQuery("""
                    SELECT intent_code, COUNT(*) AS total
                      FROM t_intent_node
                     WHERE deleted = 0
                     GROUP BY intent_code
                    HAVING COUNT(*) > 1
                    """));

            System.out.println("=== 孤儿节点 ===");
            printResults(statement.executeQuery("""
                    SELECT child.intent_code, child.parent_code
                      FROM t_intent_node child
                     WHERE child.deleted = 0
                       AND child.parent_code IS NOT NULL
                       AND NOT EXISTS (
                           SELECT 1
                             FROM t_intent_node parent
                            WHERE parent.intent_code = child.parent_code
                              AND parent.deleted = 0
                       )
                    """));

            System.out.println("=== 知识库 ===");
            printResults(statement.executeQuery("""
                    SELECT id, name, collection_name, embedding_model
                      FROM t_knowledge_base
                     WHERE deleted = 0
                     ORDER BY create_time
                    """));

            System.out.println("=== 意图节点 ===");
            printResults(statement.executeQuery("""
                    SELECT intent_code, name, level, parent_code, kind,
                           collection_name, collection_names::text AS collections,
                           enabled, deleted
                      FROM t_intent_node
                     ORDER BY sort_order, id
                    """));
        }
    }

    private static void printResults(ResultSet resultSet) throws Exception {
        int columnCount = resultSet.getMetaData().getColumnCount();
        while (resultSet.next()) {
            StringBuilder row = new StringBuilder();
            for (int i = 1; i <= columnCount; i++) {
                if (i > 1) {
                    row.append(" | ");
                }
                row.append(resultSet.getString(i));
            }
            System.out.println(row);
        }
    }

    private static Config loadConfig() throws Exception {
        String yaml = Files.readString(LOCAL_CONFIG, StandardCharsets.UTF_8);
        String appYaml = Files.readString(
                Path.of("src/main/resources/application.yml"), StandardCharsets.UTF_8);
        String url = envOrDefault("DB_URL", extractDefault(yaml, "url"));
        String username = envOrDefault("DB_USERNAME", extractDefault(yaml, "username"));
        String password = envOrDefault("DB_PASSWORD", extractDefault(yaml, "password"));
        String redisHost = envOrDefault("REDIS_HOST", extractEnvDefault(appYaml, "REDIS_HOST"));
        String redisPort = envOrDefault("REDIS_PORT", extractEnvDefault(appYaml, "REDIS_PORT"));
        String redisPassword = envOrDefault("REDIS_PASSWORD", extractEnvDefault(yaml, "REDIS_PASSWORD"));
        return new Config(url, username, password, redisHost, Integer.parseInt(redisPort), redisPassword);
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String extractDefault(String yaml, String property) {
        Matcher matcher = Pattern.compile(
                        "(?m)^\\s*" + Pattern.quote(property) + ":\\s*\\$\\{"
                                + "DB_" + property.toUpperCase() + ":([^}]+)}")
                .matcher(yaml);
        if (!matcher.find()) {
            throw new IllegalStateException("Cannot read local database property: " + property);
        }
        return matcher.group(1).trim();
    }

    private static String extractEnvDefault(String yaml, String envName) {
        Matcher matcher = Pattern.compile(
                        Pattern.quote("${" + envName + ":") + "([^}]+)}")
                .matcher(yaml);
        if (!matcher.find()) {
            throw new IllegalStateException("Cannot read local environment property: " + envName);
        }
        return matcher.group(1).trim();
    }

    private static void clearIntentCache(Config config) throws Exception {
        try (Socket socket = new Socket(config.redisHost(), config.redisPort());
             BufferedWriter writer = new BufferedWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            if (config.redisPassword() != null && !config.redisPassword().isBlank()) {
                sendCommand(writer, "AUTH", config.redisPassword());
                String authResult = reader.readLine();
                if (authResult == null || !authResult.startsWith("+OK")) {
                    throw new IllegalStateException("Redis authentication failed: " + authResult);
                }
            }
            sendCommand(writer, "DEL", "testrag:intent:tree");
            System.out.println("Intent tree Redis cache cleared: " + reader.readLine());
        }
    }

    private static void inspectQaRedis(Config config) throws Exception {
        try (Socket socket = new Socket(config.redisHost(), config.redisPort());
             BufferedWriter writer = new BufferedWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            authenticateRedis(config, writer, reader);
            sendCommand(writer, "GET", "testrag:intent:tree");
            Object intentCache = readResp(reader);
            System.out.println("Intent tree cache present: "
                    + (intentCache != null && !"null".equals(intentCache)));

            sendCommand(writer, "SCAN", "0", "MATCH", "testrag:qa:memory:*", "COUNT", "1000");
            Object scan = readResp(reader);
            List<?> scanParts = (List<?>) scan;
            if (scanParts.size() < 2 || !(scanParts.get(1) instanceof List<?> keys)) {
                System.out.println("No QA memory keys found");
                return;
            }
            System.out.println("QA memory keys: " + keys.size());
            for (Object key : keys) {
                System.out.println("--- " + key + " ---");
                sendCommand(writer, "LRANGE", key.toString(), "0", "-1");
                Object values = readResp(reader);
                if (values instanceof List<?> list) {
                    list.forEach(System.out::println);
                }
            }
        }
    }

    private static void authenticateRedis(Config config,
                                          BufferedWriter writer,
                                          BufferedReader reader) throws Exception {
        if (config.redisPassword() != null && !config.redisPassword().isBlank()) {
            sendCommand(writer, "AUTH", config.redisPassword());
            String authResult = reader.readLine();
            if (authResult == null || !authResult.startsWith("+OK")) {
                throw new IllegalStateException("Redis authentication failed: " + authResult);
            }
        }
    }

    private static Object readResp(BufferedReader reader) throws Exception {
        String line = reader.readLine();
        if (line == null || line.isEmpty()) {
            return null;
        }
        return switch (line.charAt(0)) {
            case '+', '-', ':' -> line.substring(1);
            case '$' -> {
                int length = Integer.parseInt(line.substring(1));
                if (length < 0) {
                    yield null;
                }
                String value = reader.readLine();
                yield value;
            }
            case '*' -> {
                int count = Integer.parseInt(line.substring(1));
                List<Object> values = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    values.add(readResp(reader));
                }
                yield values;
            }
            default -> line;
        };
    }

    private static void sendCommand(BufferedWriter writer, String... parts) throws Exception {
        writer.write("*" + parts.length + "\r\n");
        for (String part : parts) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            writer.write("$" + bytes.length + "\r\n" + part + "\r\n");
        }
        writer.flush();
    }

    private record Config(String url, String username, String password,
                          String redisHost, int redisPort, String redisPassword) {
    }
}
