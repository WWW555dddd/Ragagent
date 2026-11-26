# TestRAG 云服务器演示部署说明

适用环境：

- 服务器目录：`/home/admin/testrag`
- 系统：Alibaba Cloud Linux，使用 `dnf` 或 `yum`
- 演示配置：2 vCPU / 4 GiB / 50 GiB SSD，建议增加 2 GiB Swap
- 知识图谱：关闭，不部署 LightRAG 和 Neo4j
- MCP Server：默认关闭，普通知识库问答不依赖它

本文只用于简单演示，不包含高可用、集群、HTTPS 证书和正式备份方案。

## 1. 最终运行结构

主要组件和端口：

| 组件 | 端口 | 说明 |
| --- | ---: | --- |
| Nginx | 80 | 前端静态文件和 API 反向代理 |
| Spring Boot 后端 | 8090 | 只监听内网或本机 |
| PostgreSQL + pgvector | 5432 | 数据库和向量存储 |
| Redis | 6379 | 登录会话、缓存和分布式锁 |
| RocketMQ NameServer | 9876 | 异步文档处理 |
| RocketMQ Broker | 10909、10911 | 异步文档处理 |
| MinIO | 9100 | S3 兼容对象存储 |
| MCP Server | 9099 | 默认关闭，可选 |

公网安全组只需要开放：

- `22/tcp`：SSH
- `80/tcp`：演示页面
- `443/tcp`：以后配置 HTTPS 时使用

不要对公网开放 PostgreSQL、Redis、RocketMQ 和 MinIO 管理端口。

## 2. 检查服务器

登录服务器后执行：

```bash
cd /home/admin/testrag
uname -m
cat /etc/os-release
free -h
df -h
```

如果 `uname -m` 是 `aarch64`，后续 Docker 镜像必须支持 ARM64。若镜像拉取失败，优先改用 AMD64 实例或安装原生软件包。

建议先增加 2 GiB Swap。仅当服务器还没有启用 Swap 时执行：

```bash
sudo fallocate -l 2G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
free -h
```

## 3. 安装基础软件

Alibaba Cloud Linux 3 通常使用 `dnf`；旧版本可使用 `yum`。

```bash
sudo dnf install -y java-17-openjdk-devel maven nginx curl tar rsync unzip
```

检查 Java 和 Maven：

```bash
java -version
mvn -v
```

前端要求 Node.js `22.18.0` 以上。如果系统仓库版本过低，使用 NodeSource 安装：

```bash
curl -fsSL https://rpm.nodesource.com/setup_22.x -o /tmp/nodesource_setup.sh
sudo bash /tmp/nodesource_setup.sh
sudo dnf install -y nodejs
node -v
npm -v
```

安装 Docker：

```bash
sudo dnf install -y docker
sudo systemctl enable --now docker
sudo docker version
sudo docker compose version
```

如果系统没有 Docker 软件包，先配置 Alibaba Cloud Linux 对应的 Docker 软件源。国内服务器如果无法拉取 Docker Hub 镜像，需要配置阿里云容器镜像加速器。

## 4. 启动数据库和中间件

以下文件只是演示编排，放在项目根目录即可。

创建 `/home/admin/testrag/infra-compose.yml`：

```yaml
services:
  postgres:
    image: pgvector/pgvector:pg16
    container_name: testrag-postgres
    restart: unless-stopped
    environment:
      POSTGRES_DB: testrag
      POSTGRES_USER: testrag
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD}
    command:
      - postgres
      - -c
      - shared_buffers=256MB
      - -c
      - effective_cache_size=768MB
      - -c
      - max_connections=60
    ports:
      - "127.0.0.1:5432:5432"
    volumes:
      - ./data/postgres:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U testrag -d testrag"]
      interval: 5s
      timeout: 3s
      retries: 30

  redis:
    image: redis:7.4-alpine
    container_name: testrag-redis
    restart: unless-stopped
    command:
      - redis-server
      - --requirepass
      - ${REDIS_PASSWORD}
      - --maxmemory
      - 160mb
      - --maxmemory-policy
      - allkeys-lru
    ports:
      - "127.0.0.1:6379:6379"
    volumes:
      - ./data/redis:/data

  minio:
    image: minio/minio:latest
    container_name: testrag-minio
    restart: unless-stopped
    command: server /data --console-address ":9001"
    environment:
      MINIO_ROOT_USER: ${MINIO_ROOT_USER}
      MINIO_ROOT_PASSWORD: ${MINIO_ROOT_PASSWORD}
    ports:
      - "127.0.0.1:9100:9000"
      - "127.0.0.1:9101:9001"
    volumes:
      - ./data/minio:/data

  namesrv:
    image: apache/rocketmq:5.3.2
    container_name: testrag-rocketmq-namesrv
    restart: unless-stopped
    command: sh mqnamesrv
    environment:
      JAVA_OPT_EXT: "-server -Xms192m -Xmx192m -Xmn96m"
    ports:
      - "127.0.0.1:9876:9876"

  broker:
    image: apache/rocketmq:5.3.2
    container_name: testrag-rocketmq-broker
    restart: unless-stopped
    depends_on:
      - namesrv
    command: sh mqbroker -c /home/rocketmq/broker.conf
    environment:
      JAVA_OPT_EXT: "-server -Xms384m -Xmx384m -Xmn192m"
    ports:
      - "127.0.0.1:10909:10909"
      - "127.0.0.1:10911:10911"
    volumes:
      - ./rocketmq/broker.conf:/home/rocketmq/broker.conf:ro
      - ./data/rocketmq/store:/home/rocketmq/store
```

创建 `/home/admin/testrag/rocketmq/broker.conf`：

```properties
brokerClusterName=DefaultCluster
brokerName=broker-a
brokerId=0
brokerRole=ASYNC_MASTER
flushDiskType=ASYNC_FLUSH
deleteWhen=04
fileReservedTime=24
autoCreateTopicEnable=true
namesrvAddr=namesrv:9876
brokerIP1=127.0.0.1
listenPort=10911
```

创建 `/home/admin/testrag/.env`。请替换所有 `CHANGE_ME`，密码建议先使用字母和数字组合，避免 Compose 解析特殊字符：

```dotenv
POSTGRES_PASSWORD=CHANGE_ME_PG_PASSWORD
REDIS_PASSWORD=CHANGE_ME_REDIS_PASSWORD
MINIO_ROOT_USER=CHANGE_ME_MINIO_USER
MINIO_ROOT_PASSWORD=CHANGE_ME_MINIO_PASSWORD
```

启动中间件：

```bash
cd /home/admin/testrag
mkdir -p rocketmq data/postgres data/redis data/minio data/rocketmq/store
sudo docker compose --env-file .env -f infra-compose.yml up -d
sudo docker compose --env-file .env -f infra-compose.yml ps
```

等待 PostgreSQL 显示 `healthy`。查看日志：

```bash
sudo docker compose -f infra-compose.yml logs -f postgres redis minio namesrv broker
```

## 5. 初始化 PostgreSQL

以下脚本必须按顺序执行。脚本使用 `CREATE TABLE IF NOT EXISTS`，可以重复执行。

```bash
cd /home/admin/testrag
set -a
source .env
set +a

for sql in \
  backend/src/main/resources/db/t_user.sql \
  backend/src/main/resources/db/t_knowledge_base.sql \
  backend/src/main/resources/db/t_knowledge_document.sql \
  backend/src/main/resources/db/t_knowledge_chunk.sql \
  backend/src/main/resources/db/t_knowledge_vector.sql \
  backend/src/main/resources/db/t_knowledge_document_chunk_log.sql \
  backend/src/main/resources/db/t_knowledge_document_schedule.sql \
  backend/src/main/resources/db/t_qa_conversation.sql \
  backend/src/main/resources/db/t_intent_node.sql \
  backend/src/main/resources/db/agent_profile.sql \
  backend/src/main/resources/db/query_term_mapping.sql
do
  echo "初始化 $sql"
  sudo docker exec -i testrag-postgres \
    psql -v ON_ERROR_STOP=1 -U testrag -d testrag < "$sql"
done
```

验证表和管理员账号：

```bash
sudo docker exec -it testrag-postgres \
  psql -U testrag -d testrag \
  -c "SELECT id, username, role FROM t_user WHERE deleted = 0;"
```

初始管理员：

```text
账号：admin
密码：Admin@123456
```

首次登录后应立即修改密码。

`seed_intent_tree_mock.sql` 和 `seed_intent_tree_complex_mock.sql` 中包含固定的知识库 ID 和 Collection 名称，不应直接导入。普通问答在没有匹配意图时会自动回退到当前选中的知识库，因此演示不需要这些模拟意图数据。

## 6. 配置后端环境变量

创建目录和环境文件：

```bash
sudo mkdir -p /etc/testrag
sudo tee /etc/testrag/testrag.env > /dev/null <<'EOF'
SPRING_PROFILES_ACTIVE=prod
SERVER_PORT=8090

DB_URL=jdbc:postgresql://127.0.0.1:5432/testrag?client_encoding=UTF8
DB_USERNAME=testrag
DB_PASSWORD=CHANGE_ME_PG_PASSWORD

REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_PASSWORD=CHANGE_ME_REDIS_PASSWORD
REDIS_DATABASE=0

ROCKETMQ_NAME_SERVER=127.0.0.1:9876

S3_ENDPOINT=http://127.0.0.1:9100
S3_ACCESS_KEY=CHANGE_ME_MINIO_USER
S3_SECRET_KEY=CHANGE_ME_MINIO_PASSWORD
S3_REGION=us-east-1
S3_PATH_STYLE=true
S3_KB_BUCKET=testrag-sources
S3_ASSET_BUCKET=testrag-assets
# 将 SERVER_PUBLIC_IP 替换为服务器公网 IP
S3_PUBLIC_URL=http://SERVER_PUBLIC_IP/s3

RAG_GRAPH_TYPE=none
RAG_MCP_ENABLED=false
MINERU_CONCURRENCY_LIMIT=1
RAG_EMBEDDED_DESCRIBE_ENABLED=false

SILICONFLOW_API_KEY=CHANGE_ME_SILICONFLOW_KEY
MINERU_API_KEY=
EOF

sudo chown root:admin /etc/testrag/testrag.env
sudo chmod 640 /etc/testrag/testrag.env
```

必须处理：

- 把数据库、Redis 和 MinIO 密码改成与 `.env` 一致的值。
- 填写有效的 `SILICONFLOW_API_KEY`，否则 Embedding、重排和问答生成会失败。
- 需要 MinerU 解析 PDF、Word、PPT 或 Excel 时填写 `MINERU_API_KEY`。
- 把 `SERVER_PUBLIC_IP` 替换成实际公网 IP。
- 保持 `RAG_GRAPH_TYPE=none`，不要设置为 `lightrag`。

## 7. 构建并启动 Spring Boot

2 GiB 交换空间虽然是 Swap，但构建 Maven 时仍应限制内存：

```bash
cd /home/admin/testrag/backend
export MAVEN_OPTS="-Xmx768m -XX:MaxMetaspaceSize=256m"
mvn -DskipTests clean package
ls -lh target/testrag-0.0.1-SNAPSHOT.jar
```

创建 systemd 服务：

```bash
sudo tee /etc/systemd/system/testrag-backend.service > /dev/null <<'EOF'
[Unit]
Description=TestRAG Spring Boot Backend
After=network-online.target docker.service
Wants=network-online.target

[Service]
Type=simple
User=admin
Group=admin
WorkingDirectory=/home/admin/testrag/backend
EnvironmentFile=/etc/testrag/testrag.env
Environment="JAVA_OPTS=-Xms384m -Xmx1024m -XX:MaxMetaspaceSize=256m -XX:ReservedCodeCacheSize=128m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError"
ExecStart=/usr/bin/java $JAVA_OPTS -jar /home/admin/testrag/backend/target/testrag-0.0.1-SNAPSHOT.jar
Restart=on-failure
RestartSec=10
SuccessExitStatus=143
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=multi-user.target
EOF

sudo systemctl daemon-reload
sudo systemctl enable --now testrag-backend
sudo systemctl status testrag-backend --no-pager
```

实时查看启动日志：

```bash
sudo journalctl -u testrag-backend -f
```

看到类似 `Started TestragApplication` 后再继续。

如果后端启动失败：

```bash
sudo journalctl -u testrag-backend -n 200 --no-pager
sudo docker compose -f /home/admin/testrag/infra-compose.yml ps
```

## 8. 构建前端

当前前端默认隐藏知识图谱。执行：

```bash
cd /home/admin/testrag/frontend
npm ci
VITE_KNOWLEDGE_GRAPH_ENABLED=false npm run build
```

如果 `npm ci` 因锁文件问题失败，可执行：

```bash
npm install
npm run build
```

构建结果位于：

```text
/home/admin/testrag/frontend/dist
```

## 9. 配置 Nginx

创建 `/etc/nginx/conf.d/testrag.conf`：

```nginx
server {
    listen 80;
    server_name _;

    root /var/www/testrag;
    index index.html;
    client_max_body_size 100m;

    location /api/ {
        proxy_pass http://127.0.0.1:8090/;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 300s;
        proxy_send_timeout 300s;
    }

    location /s3/ {
        proxy_pass http://127.0.0.1:9100/;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_buffering off;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

部署前端文件并启动 Nginx：

```bash
sudo mkdir -p /var/www/testrag
sudo rsync -a /home/admin/testrag/frontend/dist/ /var/www/testrag/
sudo chown -R root:root /var/www/testrag
sudo chmod -R a+rX /var/www/testrag

sudo nginx -t
sudo systemctl enable --now nginx
sudo systemctl reload nginx
```

如果 Alibaba Cloud Linux 启用了 SELinux，并且 Nginx 返回 403，请检查：

```bash
getenforce
sudo ls -Zd /var/www/testrag
```

## 10. 配置系统防火墙

如果启用了 firewalld：

```bash
sudo firewall-cmd --permanent --add-service=http
sudo firewall-cmd --permanent --add-service=https
sudo firewall-cmd --reload
```

同时在阿里云安全组中开放 `80/tcp`。不要开放 `5432`、`6379`、`9100`、`9101`、`9876` 和 `10911`。

## 11. 验证服务

检查端口：

```bash
sudo ss -lntp | grep -E ':(80|8090|5432|6379|9100|9876|10911)\b'
```

检查后端是否响应：

```bash
curl -i http://127.0.0.1:8090/auth/me
```

返回未登录或 HTTP 401 是正确的，说明后端已经启动。

检查前端：

```bash
curl -I http://127.0.0.1/
```

应返回 HTTP 200。

浏览器访问：

```text
http://服务器公网IP/
```

使用演示账号登录，然后：

1. 修改管理员密码。
2. 创建知识库。
3. 先上传一个小型 TXT 或 Markdown 文档。
4. 点击分块并等待状态完成。
5. 在智能问答页面提问。

前端不应显示“知识图谱管理”菜单，问答页也不应显示图谱命中标签。

## 12. 常用运维命令

查看后端状态：

```bash
sudo systemctl status testrag-backend
sudo journalctl -u testrag-backend -n 200 --no-pager
```

查看中间件：

```bash
cd /home/admin/testrag
sudo docker compose -f infra-compose.yml ps
sudo docker compose -f infra-compose.yml logs --tail=200 postgres redis minio namesrv broker
```

重启：

```bash
sudo systemctl restart testrag-backend
sudo systemctl reload nginx
```

停止：

```bash
sudo systemctl stop testrag-backend
sudo systemctl stop nginx
cd /home/admin/testrag
sudo docker compose -f infra-compose.yml stop
```

## 13. 常见问题

### 登录提示用户名或密码错误

确认已执行 `t_user.sql`：

```bash
sudo docker exec -it testrag-postgres \
  psql -U testrag -d testrag \
  -c "SELECT username, role FROM t_user;"
```

### 后端启动时数据库连接失败

```bash
sudo docker exec -it testrag-postgres pg_isready -U testrag -d testrag
sudo journalctl -u testrag-backend -n 100 --no-pager
```

检查 `/etc/testrag/testrag.env` 中的 `DB_URL`、`DB_USERNAME` 和 `DB_PASSWORD`。

### 后端启动时 Redis 或对象存储失败

`StorageInitializer` 会在启动阶段连接 Redis 和 MinIO。确认：

```bash
cd /home/admin/testrag
set -a
source .env
set +a

sudo docker ps --filter name=testrag-
sudo docker exec testrag-redis redis-cli -a "$REDIS_PASSWORD" ping
curl -I http://127.0.0.1:9100/minio/health/live
```

如果 Redis 密码包含 `#`、`$`、空格等特殊字符，建议先改为字母和数字组合。

### 文档上传或分块失败

检查 MinIO、RocketMQ 和后端日志：

```bash
sudo docker logs --tail=200 testrag-minio
sudo docker logs --tail=200 testrag-rocketmq-broker
sudo journalctl -u testrag-backend -n 300 --no-pager
```

### 问答返回“未检索到相关内容”或外部模型报错

检查：

- `SILICONFLOW_API_KEY` 是否有效。
- 文档是否已经完成分块。
- 知识库是否有可用向量。
- 服务器能否访问 `https://api.siliconflow.cn`。

### 页面显示 502

Nginx 无法连接后端。执行：

```bash
sudo ss -lntp | grep 8090
sudo systemctl status testrag-backend
sudo journalctl -u testrag-backend -n 100 --no-pager
```

### 2C4G 出现 OOM

```bash
free -h
sudo journalctl -k | grep -i -E 'out of memory|oom-kill'
```

处理方法：

- 确认知识图谱和 MCP 没有启动。
- 确保后端使用本文的 `-Xmx1024m`。
- 不要同时解析多个大文件。
- 保持 `MINERU_CONCURRENCY_LIMIT=1`。
- 确认 2 GiB Swap 已启用。

## 14. 可选：启动 MCP Server

只在确实需要 MCP 工具演示时启动。

构建：

```bash
cd /home/admin/testrag/mcp-server
export MAVEN_OPTS="-Xmx512m -XX:MaxMetaspaceSize=192m"
mvn -DskipTests clean package
```

创建 systemd 服务：

```bash
sudo tee /etc/systemd/system/testrag-mcp.service > /dev/null <<'EOF'
[Unit]
Description=TestRAG MCP Server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=admin
Group=admin
WorkingDirectory=/home/admin/testrag/mcp-server
Environment="MCP_SERVER_PORT=9099"
Environment="JAVA_OPTS=-Xms128m -Xmx256m"
ExecStart=/usr/bin/java $JAVA_OPTS -jar /home/admin/testrag/mcp-server/target/testrag-mcp-server-0.0.1-SNAPSHOT.jar
Restart=on-failure
RestartSec=10

[Install]
WantedBy=multi-user.target
EOF

sudo systemctl daemon-reload
sudo systemctl enable --now testrag-mcp
```

然后把 `/etc/testrag/testrag.env` 中的：

```dotenv
RAG_MCP_ENABLED=false
```

改成：

```dotenv
RAG_MCP_ENABLED=true
```

并重启后端：

```bash
sudo systemctl restart testrag-backend
```

## 15. 恢复知识图谱

本次演示不需要 LightRAG 和 Neo4j。以后恢复时需要：

1. 部署 LightRAG 和 Neo4j。
2. 后端设置 `RAG_GRAPH_TYPE=lightrag`。
3. 前端设置 `VITE_KNOWLEDGE_GRAPH_ENABLED=true` 并重新构建。
4. 重启后端并重新部署 `dist`。

在当前演示配置中，问答只使用 pgvector 向量检索和 BM25，不会加入知识图谱结果。
