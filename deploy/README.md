# 部署说明（本地 / 生产服务器）

本项目分三部分：Vue 3 前端（`frontend/`）、Spring Boot 后端（`backend/`）、
MySQL 8 数据库；Nginx 只负责“静态文件 + 反代 /api”，本身不存业务数据。

## 1. 准备环境

- JDK 17（后端）、Node.js 18+（前端构建）、MySQL 8、Nginx
- 检查版本：`java -version`、`node -v`、`mysql --version`、`nginx -v`

## 2. 建库建表

```sql
CREATE DATABASE attendance DEFAULT CHARSET utf8mb4;
-- 然后执行建表脚本（业务表 + WarmFlow 8 张 flow_* 表 + 操作日志表）
mysql -uroot -p attendance < backend/src/main/resources/db/mysql/schema.sql
```

> 启动时后端也会自动执行一次建表脚本（`spring.sql.init.mode=always`，
> 全部 `IF NOT EXISTS`），所以这一步和下面启动后端的顺序可以互换。

## 3. 配置后端

编辑 `backend/src/main/resources/application.properties`：

- `spring.datasource.url/username/password`：改成真实的 MySQL 地址和账号密码
  （不要把真实密码提交进仓库）
- `dingtalk.app-key / app-secret / group-id`：没有真实钉钉应用时保持占位值，
  并保持 `dingtalk.mock-mode=true`（演示数据同步，不调钉钉接口）
- 其余配置（Sa-Token 有效期 8 小时、WarmFlow 流程定义、年假规则、容忍分钟数）
  按需修改，见主 README。

## 4. 构建前端

```bash
cd frontend
npm install
npm run build        # 产物在 frontend/dist/
```

## 5. 构建并运行后端

```bash
cd backend
mvn -DskipTests package
java -jar target/attendance-system-1.0.0.jar
# 后端默认监听 8080（改端口见 application.properties 的 server.port）
```

> 无 MySQL 的机器可用 H2 演示验证：
> `java -jar target/attendance-system-1.0.0.jar --spring.profiles.active=h2`
> （H2 仅用于演示验证，生产/本地正式使用请用 MySQL。）

后台常驻（systemd 示例，路径按实际改）：

```ini
# /etc/systemd/system/attendance.service
[Unit]
Description=Attendance System Backend
After=network.target mysql.service

[Service]
WorkingDirectory=/opt/attendance-system/backend
ExecStart=/usr/bin/java -jar /opt/attendance-system/backend/target/attendance-system-1.0.0.jar
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

```bash
systemctl daemon-reload && systemctl enable --now attendance
```

## 6. 配置 Nginx

1. 把 `deploy/nginx/nginx.conf` 里的 `root` 改成你自己的 `frontend/dist` 绝对路径
   （例如 `/opt/attendance-system/frontend/dist`），`server_name` 改成域名或 IP；
   后端不在本机时改 `upstream attendance_backend` 里的地址。
2. 检查配置：
   ```bash
   nginx -t -c /opt/attendance-system/deploy/nginx/nginx.conf -p /etc/nginx
   ```
   （直接用本文件启动时用 `-c` 指定它；放到 `/etc/nginx/conf.d/` 里时只保留
   server 块，再 `nginx -t`。）
3. 启动/重载：
   ```bash
   nginx -c /opt/attendance-system/deploy/nginx/nginx.conf
   # 或系统 Nginx：nginx -s reload
   ```

## 7. 验证

1. 浏览器打开 `http://<服务器地址>/`，应看到登录页
2. 用演示账号登录：`admin / admin123`（管理员）、`hr / hr123`（人事）、
   `techmgr / tech123`（技术部负责人）——**演示账号仅供试用，正式使用前务必改密码**
3. 检查后端接口（已登录时）：
   ```bash
   curl http://127.0.0.1:8080/api/auth/me -H "satoken: <登录返回的 token>"
   ```
   应返回当前用户信息；未登录时返回 401。
4. 进“操作日志”页，应能看到登录、排班、审批等记录；部门负责人只能看到本部门的日志。

## 目录说明

- `deploy/nginx/nginx.conf`：Nginx 配置（静态文件 + `/api/` 反代 + 可选 HTTPS）
- `deploy/README.md`：本文件

## 6. Docker Compose 一键部署（可选，2026-12-04 新增）

不想在服务器上手装 JDK / Node / MySQL / Nginx 时，用项目根目录的
`docker-compose.yml`（MySQL 8 + 后端 + 前端构建 + Nginx）：

```bash
cd <项目根目录>          # docker-compose.yml 所在目录
docker compose up -d --build
docker compose logs -f backend
```

- 访问 `http://<服务器地址>/`，演示账号 `admin` / `admin123`（正式使用前务必改密码）。
- 数据库密码默认 `attendance123`；改密码只改一处——启动前在项目根目录建
  `.env` 文件写 `DB_ROOT_PASSWORD=你的密码`（不要把真实密码写进
  `docker-compose.yml` 提交进仓库）。
- 后端日志落到宿主机 `backend/logs/`；停掉用 `docker compose down`
  （数据卷默认保留），`docker compose down -v` 会清空数据库，慎用。
- Nginx 配置在 `deploy/docker/nginx.conf`（与 `deploy/nginx/nginx.conf` 的
  区别是 root 与反代地址改成了容器内的路径/服务名）。
- **未验证**：写这份文件时本机无 Docker，`docker compose config` 与实际
  `up` 均未跑过；构建需要能访问 Maven Central 与 npm registry 的网络。
