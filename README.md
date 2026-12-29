# MiniOJ 在线判题系统

MiniOJ 是一个基于 Spring Boot 的在线判题系统（Online Judge）。用户注册登录后可以浏览题目、提交 Java / Python 代码，后台 Worker 在 Docker 容器中编译并逐用例运行代码，返回 AC / WA / TLE / MLE / CE / RE / OLE / SE 等判定结果，并提供提交记录查询、逐用例详情与排行榜。管理员可以通过后台管理题目与测试点。

系统采用单体架构：Web 与判题 Worker 部署在同一个 Spring Boot 应用中，判题由后台线程池异步执行；前端使用 Thymeleaf 服务端渲染，配合少量原生 JS 轮询判题状态。

## 功能

- **用户与权限**：注册、登录、退出；Spring Security 表单登录、BCrypt 密码存储、CSRF 防护；`USER` / `ADMIN` 两种角色。
- **题目管理**：公开题目列表、题目详情（题面与样例输入输出）、代码提交表单；管理后台 `/admin/problems` 支持题目新增、编辑、软删除，以及测试点新增、编辑、删除（可标记样例 / 隐藏）。
- **异步判题**：提交进入 `PENDING` 队列，后台线程池领取并判题；前端通过轮询 API 获取状态。
- **Docker 沙箱**：在独立容器中隔离编译与运行 Java / Python 代码，支持 8 种结果码与判定优先级。
- **提交记录**：我的提交列表、提交详情（逐用例状态、编译输出、样例输出预览）。
- **排行榜**：按去重 AC 题数、总提交数、首次 AC 时间排序；只统计公开且未删除题目上的提交与 `USER` 角色用户。
- **会话与接口行为**：页面请求会话失效时跳转登录页并提示“登录已过期”；`/api/**` 未登录或会话过期返回 HTTP 401 和 JSON `{"message":"未登录或会话已过期"}`，前端轮询收到 401 后停止轮询并跳转登录；`/api/**` 的 CSRF 校验失败返回 403 JSON `{"message":"页面已过期或 CSRF 校验失败，请刷新后重试"}`。
- **提交与限流保护**：登录/注册按 IP 限流（CSRF 校验通过后才计入配额）；提交接口支持按用户限每分钟速率与未完成任务排队数上限（默认 60 次/分、50 个排队任务，超限返回 429）。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 语言 | Java 17 |
| 框架 | Spring Boot 3.5.6（Web / Security / Validation / Thymeleaf） |
| 持久层 | MyBatis-Plus 3.5.7 + MySQL 8.4（InnoDB，utf8mb4） |
| 安全 | Spring Security（表单登录、BCrypt、CSRF、角色权限） |
| 判题 | Docker CLI + `eclipse-temurin:17-jdk` / `python:3.12-slim` |
| 测试 | JUnit 5 + Spring Boot Test + Mockito（`@MockitoBean`），真实 MySQL 测试库 |
| CI | GitHub Actions |

## 架构说明

```
浏览器（Thymeleaf 页面 + 少量 JS 轮询）
        │
        ▼
Spring MVC  Controller / REST API (/api/submissions)
        │
        ├── AuthController / ProblemController / AdminProblemController
        ├── SubmissionPageController / LeaderboardController
        │
        ▼
Service 层
        ├── SubmissionService（创建提交、归属校验、详情组装）
        ├── ProblemService（题目与测试点规则）
        └── SubmissionCoordinator（原子领取、心跳、恢复、结果落库）
        │
        ▼
MySQL 8.4（users / problems / test_cases / submissions / submission_cases）
        ▲
        │  Poll / Claim / Complete
JudgeScheduler（定时轮询领取 + 心跳恢复）
        │
        ▼
JudgeWorker（编译 → 逐用例运行 → 汇总判定）
        │
        ▼
DockerCodeRunner（docker run 隔离容器 + 输出/超时监控 + docker inspect）
```

核心包结构（`src/main/java/com/example/minioj/`）：

- `auth/`：`DbUserDetailsService`、`AppUserPrincipal`
- `config/`：`SecurityConfig`、`RateLimitFilter`、`DataInitializer`（初始化 admin 账号）与 `ExampleProblemSeeder`（示例题事务初始化）、`SchemaMigration`（老库列与索引幂等迁移）、`SubmissionQuotaGuard` 相关配置
- `problem/`：题目实体、表单、Mapper、`ProblemService`、测试点
- `submission/`：提交实体、`SubmissionService`、`SubmissionCoordinator`、Mapper（含原子领取 SQL）
- `judge/`：`JudgeScheduler`、`JudgeWorker`、`DockerCodeRunner`、`DockerCommandBuilder`、`OutputComparator`、`VerdictDecider`、`Verdict`、`Termination`、`Language`
- `leaderboard/`：`LeaderboardMapper`、`LeaderboardService`
- `web/`：页面 Controller、`web/admin/`、`web/api/`

## 判题流程

1. 用户提交代码，`submissions` 写入一行 `status = PENDING`。
2. `JudgeScheduler` 以固定间隔（默认 1 秒）轮询，最多并发 `oj.judge.threads`（默认 2）个 Worker。
3. 领取任务使用 `SELECT id FROM submissions WHERE status = 'PENDING' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`，随后条件更新为 `JUDGING`，并写入随机 UUID `judge_token`（以 `status = 'PENDING'` 为条件）。多个 Worker 并发领取时由 `SKIP LOCKED` 避免争抢同一行。
4. Worker 启动心跳线程，每 10 秒执行 `UPDATE ... SET judge_heartbeat_at = NOW(3) WHERE id = ? AND status = 'JUDGING' AND judge_token = ?`。
5. 编译阶段：Java 使用 `javac -encoding UTF-8 Main.java`，Python 使用 `python3 -c "compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')"`（只做语法检查，不写字节码缓存），基础编译限时 15 秒（超时后 kill 并强制清理编译容器，最坏墙钟还需额外十余秒清理等待），超时判 CE；编译结束 `finally` 中兜底执行 `docker rm -f` 清理可能残留的编译容器；编译输出截断到 16384 字符。
6. 运行阶段：按测试点顺序逐条执行，每个测试点一个容器；遇到第一个非 AC 的结果即停止后续用例；全部通过则整体为 AC。每个用例除题目时间限制外还有收敛等待上限：watchdog 在 `ceil(时间限制 × 语言系数)` 到期后尝试 `docker kill` 并定期重试；若宿主进程在额外 `oj.judge.run-termination-grace-ms`（默认 5000ms）内仍未退出，会强制销毁该 `docker run` 进程并继续后续清理。若超时标志已触发，但容器 inspect 确认未 OOM 且干净 `exit 0`，按自然完成处理（避免宿主 CLI 晚几十毫秒退出被误判 TLE）。运行期容器已创建但退出码为 125/127/128 且 stderr 前部含 Docker 报错时判为 Docker 基础设施错误（SE），用户程序自身退出 127 仍判 RE。
7. 结果落库使用 `WHERE status = 'JUDGING' AND judge_token = ?` 的条件更新，只有更新成功才写入逐用例记录；心跳若发现 token 已失效（`heartbeat` 返回 false），Worker 立即停止后续测试点且不写回结果；超时 Worker 的迟到结果会被丢弃。
8. 恢复机制：每 30 秒扫描 `status = 'JUDGING'` 且（`judge_heartbeat_at IS NULL` 或心跳早于阈值）且超过 `oj.judge.stale-timeout-ms`（默认 60 秒）的提交：`attempt_count` 未达 `oj.judge.max-attempts`（默认 3）时重置为 `PENDING` 并清空 token 等待重新领取，达到上限则直接置为 `FINISHED` + `SE` 结束。token 围栏保证结果只被首个有效回写生效（不保证代码绝对只执行一次）。

### 判定优先级（`VerdictDecider`）

1. Docker 不可用 / 容器执行基础设施错误（含运行期退出码 125/127/128 且 stderr 前部为 Docker 自身报错）→ `SE`
2. 输出超限 → `OLE`
3. 超时（墙钟时间超过 `ceil(时间限制 × 语言时间系数)`）→ `TLE`
4. 容器被 OOM Kill，或退出码非 0 且为 137 / stderr 含 `OutOfMemoryError`、`MemoryError` → `MLE`（退出码为 0 时不因 stderr 关键词误判 MLE）
5. 退出码非 0 → `RE`
6. 输出标准化后与期望一致 → `AC`
7. 退出码 0 但输出不一致 → `WA`

### 结果码

| 结果码 | 含义 |
| --- | --- |
| AC | Accepted，全部测试点通过 |
| WA | Wrong Answer，运行正常结束但输出与期望不一致 |
| TLE | Time Limit Exceeded，超过时间限制 |
| MLE | Memory Limit Exceeded，超出内存限制（OOM Kill / 非 0 退出码 137 / 非 0 退出且 stderr 含堆或 Python 内存错误） |
| CE | Compile Error，编译阶段失败 |
| RE | Runtime Error，运行阶段非零退出 |
| OLE | Output Limit Exceeded，输出超过 1 MiB |
| SE | System Error，判题基础设施错误（如 Docker 不可用、镜像/容器异常） |

### 输出比较规则（`OutputComparator`）

- 行尾统一为 LF（`\r\n`、`\r` 转为 `\n`）；
- 每行去除行尾空格与制表符；
- 去除输出末尾的空行；
- **不忽略**行首空白与行内空白，不忽略行中间空行。

### 状态机

`PENDING`（排队中）→ `JUDGING`（判题中）→ `FINISHED`（完成）；心跳丢失且未超重试上限的 `JUDGING` 超时回收为 `PENDING`，超过上限则直接 `FINISHED`（`SE`）。

## 语言与资源限制

| 项 | 规则 |
| --- | --- |
| 支持语言 | `JAVA`（`eclipse-temurin:17-jdk`，入口类 `Main`，`Main.java`）；`PYTHON`（`python:3.12-slim`，`main.py`） |
| 时间限制 | 按题目 `time_limit_ms` × 语言时间系数（Java、Python 均为 `2.0`），向上取整；墙钟含容器启动开销，后台可设 500–10000 ms |
| 题目内存范围 | 后台可设 128–1024 MB（避免 Java `-Xmx` 保底 64M 吃满小容器限额） |
| 内存上限 | 运行容器 `--memory {limit}m --memory-swap {limit}m`（禁用 swap 扩张） |
| Java 堆 | `-Xmx` 为 `max(64, floor(memoryLimitMb × 0.6))` MB，并带 `-XX:-UsePerfData` |
| 输出上限 | stdout + stderr 合计 1 MiB（1048576 字节），超出后终止容器并判 OLE；OLE 与 TLE 独立记录，OLE 优先于 TLE |
| 编译超时 | 基础编译限时 15 秒（超时判 CE，外层 finally 强制 `docker rm -f` 清理容器，含清理最坏墙钟约 31 秒）；Docker/可执行文件缺失或退出码 125 等基础设施错误判 SE |
| 运行强制收敛 | 超时或输出超限后，若宿主 `docker run` 进程在额外 5 秒内未退出，则强制销毁进程并继续清理（`run-termination-grace-ms`） |
| 心跳 / 恢复 | 心跳间隔 10 秒；超过 `stale-timeout-ms`（默认 60 秒）未心跳进入恢复，最多尝试 `max-attempts`（默认 3）次，超限判 SE；恢复扫描间隔 30 秒；孤儿判题目录超 2 小时定期清理 |
| 编译输出上限 | 16384 字符（超出截断） |
| 样例输出预览 | 仅样例测试点保留 stdout 预览，截断到 500 字符；隐藏用例不保存输出 |

### 沙箱隔离

运行容器（`DockerCommandBuilder.runArgs`）：

- `--network none`：无网络；
- `--memory {limit}m --memory-swap {limit}m`：内存与 swap 双重限制；
- `--cpus 1`、`--pids-limit 64`：限制 CPU 与进程数；
- `--user 65534:65534`、`--ulimit nofile=256:256`：以非 root 用户运行并限制文件描述符数量；
- `--read-only`：根文件系统只读；`--tmpfs /tmp:rw,noexec,nosuid,size=64m,mode=1777` 是唯一可写目录（程序需要写临时文件时应写到 `/tmp`）；
- 仅将本次判题目录**只读**挂载到 `/workspace:ro`；
- `--cap-drop ALL`、`--security-opt no-new-privileges`、`--pull never`（缺镜像直接报 SE，不在判题中超时计时内拉取镜像）；
- 容器名包含提交 ID 与随机 `judge_token`（`oj-run-{submissionId}-{token}-{caseNo}`）；判题结束会 `docker rm -f` 清理容器，并删除工作目录。

编译容器（`DockerCommandBuilder.compileArgs`）：`--rm`、`--network none`、`--memory 512m`、`--cpus 1`、`--pids-limit 64`、`--user 65534:65534`、`--ulimit nofile=256:256`、`--read-only`、`--tmpfs /tmp:...,mode=1777`、`--cap-drop ALL`、`--security-opt no-new-privileges`，仅将同一判题目录读写挂载到 `/workspace:rw`（用于编译产物）；编译超时会 `docker kill`，外层 `finally` 还会兜底执行 `docker rm -f` 防止强杀 CLI 后残留 `oj-compile-*` 容器。判题目录在 POSIX 文件系统上编译阶段设为 `0773`、源文件设为 `0644`，编译结束后目录收紧为 `0755`、文件设为 `0644`（非 POSIX 共享挂载不修改权限）；这样容器内 uid 65534 只在编译阶段能写入编译产物。Python 编译改为内存中的 `compile(...)`，不产生 `__pycache__`。

> **安全边界**：Docker 容器与宿主机共享内核，上述参数提供容器级隔离与资源限制，但不等同于虚拟机或专业沙箱。本项目未实现自定义 seccomp 策略、系统调用过滤等额外加固，仅建议在本地或私有可信环境使用，不要将判题服务直接暴露给不受信任的公网用户。

## 快速开始

### 环境要求

- JDK 17
- MySQL 8.4（可通过 Docker Compose 启动，或使用本机安装的 MySQL）
- Docker Desktop / Docker Engine（用于实际执行判题）

### 1. 启动数据库

使用 Docker：

```bash
docker compose up -d mysql
```

`docker-compose.yml` 会启动 `mysql:8.4` 容器并映射到 `127.0.0.1:33306`（仅本机可连），数据库名 `mini_oj`，root 空密码。首次拉取镜像初始化数据目录可能需要几十秒，建议先运行 `docker compose ps` 确认状态为 `healthy`（已配健康检查）再启动应用。

或者直接使用本机 MySQL 8.4（Windows 脚本）：

```powershell
& '.\scripts\db-local.ps1' start
# 停止（由本脚本启动的实例）
& '.\scripts\db-local.ps1' stop
```

脚本会把 MySQL 数据放在仓库内 `data/mysql/`，监听 `33306`。

### 2. 启动应用

首次判题前先拉取两个运行镜像（判题容器使用 `--pull never`，不会在判题过程中联网拉取）：

```bash
docker pull eclipse-temurin:17-jdk
docker pull python:3.12-slim
```

如果无法直连 Docker Hub，可先用可用的镜像源拉取，再 `docker tag` 成上面两个镜像名。

```bash
# Windows
.\mvnw.cmd spring-boot:run

# macOS / Linux
./mvnw spring-boot:run
```

启动后访问 <http://localhost:8080>。首次启动会自动建表（`src/main/resources/schema.sql`）并通过 `SchemaMigration` 对已存在的老库幂等补齐缺失列与索引/唯一约束（含重复数据预检，存在重复记录时给出明确报错；多实例并发启动撞 MySQL 1060/1061 重复定义错误会自动跳过），随后初始化：

- 管理员账号 `admin / admin123`（仅用于本地演示）；首次创建时使用环境变量 `OJ_ADMIN_PASSWORD`（默认 `admin123`）作为初始密码；若账号已存在、配置了非默认的 `OJ_ADMIN_PASSWORD` 且与当前密码不匹配，启动时会更新 `admin` 的密码。普通用户请通过 `/register` 注册；
- 两道示例题：`A+B Problem`、`最大值`，各带 1 个样例测试点和 1 个隐藏测试点。

判题依赖 Docker 与两个镜像（`eclipse-temurin:17-jdk`、`python:3.12-slim`）；运行应用的 JVM 进程 PATH 中需要能找到 `docker` 命令（Windows 下 Docker Desktop 一般为 `C:\Program Files\Docker\Docker\resources\bin`），找不到时提交会被判为 `SE`。Docker Hub 访问受限时，可先使用可用镜像源拉取再 `docker tag` 为上述镜像名。

### 3. 判题演示脚本（可选）

在应用已启动、Docker 可用时，使用 Git Bash 运行：

```bash
BASE_URL=http://127.0.0.1:8080 bash scripts/judge-demo.sh
```

脚本会注册演示用户并提交 Java / Python 代码，验证 Java AC、Python AC、Java WA、Java CE、Python RE、Python TLE、Python MLE、Python OLE 共 8 个场景。脚本需要 `python3` 可用。

## 环境变量

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `OJ_PORT` | `8080` | HTTP 端口 |
| `OJ_DB_HOST` | `127.0.0.1` | MySQL 主机 |
| `OJ_DB_PORT` | `33306` | MySQL 端口 |
| `OJ_DB_NAME` | `mini_oj` | 数据库名（`createDatabaseIfNotExist=true` 会自动创建） |
| `OJ_DB_USERNAME` | `root` | MySQL 用户名 |
| `OJ_DB_PASSWORD` | 空 | MySQL 密码 |
| `OJ_ADMIN_PASSWORD` | `admin123` | `admin` 账号密码：首次创建时作为初始密码；已存在时若配置为非默认值且与当前密码不同则启动时更新 |
| `OJ_JUDGE_ENABLED` | `true` | 是否启用后台判题调度器 |
| `OJ_JUDGE_STALE_TIMEOUT_MS` | `60000` | `JUDGING` 提交心跳超时阈值（含 `judge_heartbeat_at IS NULL` 的行） |
| `OJ_JUDGE_MAX_ATTEMPTS` | `3` | 超时恢复最大尝试次数（`attempt_count` 达上限后置为 `SE`） |
| `OJ_JUDGE_SUBMISSION_RATE_PER_MINUTE` | `60` | 每用户每分钟最多提交次数（单实例内存窗口，≤0 关闭） |
| `OJ_JUDGE_MAX_QUEUED_PER_USER` | `50` | 每用户最多同时处于 `PENDING`/`JUDGING` 的提交数（≤0 关闭） |
| `OJ_RATE_LIMIT_ENABLED` | `true` | 是否启用登录/注册限流（按客户端 IP，60 秒固定窗口；窗口长度可用 `oj.rate-limit.window-ms` 调整） |
| `OJ_LOGIN_RATE_LIMIT_PER_MINUTE` | `10` | 每个 IP 每分钟最多 POST `/login` 次数，超限返回 HTTP 429 |
| `OJ_REGISTER_RATE_LIMIT_PER_MINUTE` | `5` | 每个 IP 每分钟最多 POST `/register` 次数，超限返回 HTTP 429 |
| `OJ_TOMCAT_MAX_POST_SIZE` | `25MB` | Tomcat 表单 POST 体上限（`server.tomcat.max-http-form-post-size`，保证近 1,000,000 字符测试点连同 CSRF 表单字段可正常解析） |
| `OJ_TOMCAT_MAX_SWALLOW_SIZE` | `25MB` | Tomcat 最大吞读体量（`server.tomcat.max-swallow-size`） |
| `OJ_TEST_DB_PORT` | `33306` | 测试 profile（`application-test.yml`）连接的 MySQL 端口，测试库名固定为 `mini_oj_test` |

登录/注册限流过滤器挂载在 Spring Security 链 `CsrfFilter` **之后**（CSRF 被拒绝的请求不消耗限流配额），匹配时去掉 contextPath；限流仍是**单实例内存计数**（多实例不共享配额），并定期清理过期窗口。反向代理部署时需配置 `server.forward-headers-strategy`（让 `getRemoteAddr()` 取到真实客户端 IP）并禁止绕过代理直连应用端口。

其他判题参数通过 Spring 配置项 `oj.judge.*` 覆盖（默认值见 `JudgeProperties`）：`threads=2`、`poll-interval-ms=1000`、`recovery-interval-ms=30000`、`heartbeat-interval-ms=10000`、`docker-bin=docker`、`work-dir=./data/judge`、`compile-timeout-seconds=15`、`output-limit-bytes=1048576`、`compile-output-limit-chars=16384`、`run-termination-grace-ms=5000`、`stale-timeout-ms=60000`、`max-attempts=3`、`submission-rate-per-minute=60`、`max-queued-per-user=50`。例如：

```bash
java -jar target/mini-oj-0.0.1-SNAPSHOT.jar --oj.judge.threads=4
```

## 测试

测试使用真实 MySQL 测试库 `mini_oj_test`（非内存数据库），运行前需先启动 MySQL（默认连接 `127.0.0.1:33306`）：

```bash
./mvnw test

# 自定义测试库端口
OJ_TEST_DB_PORT=3306 ./mvnw test
```

测试覆盖：

- 输出比较与判定优先级（含 Docker 错误、超时、OOM、编译失败等）；
- 题目 / 测试点管理、权限与校验（含测试点顺序号唯一、并发删除最后两个测试点仍至少保留一个）；
- 提交创建、归属校验、提交限速与排队配额（429）、我的提交列表与详情；
- 原子领取、心跳、NULL 心跳恢复、同 token 并发 `complete` 仅生效一次、Token 围栏条件更新；
- Worker 逐用例判定、样例预览、编译输出截断、心跳 token 失效立即中止剩余用例；
- 沙箱边界单测：超时后干净 exit 0 不覆盖为 TLE、运行期 Docker 退出码 125/127/128 判 SE 与用户 127 区分、`run` 中断清理与标志恢复、编译超时容器兜底删除；
- 排行榜去重 AC 与排序规则（只统计公开未删除题目上的提交）；
- 认证边界（匿名 `/api/**` 返回 401 JSON，页面跳转登录）、登录页会话过期提示、时间格式渲染；
- 管理密码初始化和环境变量更新；
- 登录/注册限流（429，且 CSRF 失败不消耗限流配额）、真实多线程并发初始化示例题只产生一套数据、停机中断保留提交供恢复、超大测试点拒绝、无测试点题目不可恢复；
- 真实 HTTP 超大表单回归（2.5MB 测试点表单 CSRF 与标题字段正常解析）、`/api/submissions` CSRF 失败中文 JSON `message`；
- 老库 Schema 幂等迁移（1060/1061 并发冲突容忍、重复数据预检报错）；
- Docker 沙箱：命令构造测试、运行超时/输出超限与强制收敛、只读工作目录与可写 `/tmp` 的真实容器测试。

本地默认 `./mvnw test` 会跳过 5 个真实容器测试；真实容器测试需显式加 `-Doj.docker.it=true`（镜像已预拉取）或单独指定测试类：

```bash
./mvnw -Dtest=DockerCodeRunnerDockerTest -Doj.docker.it=true test
```

## 持续集成

仓库提供 GitHub Actions 工作流（`.github/workflows/ci.yml`）：

- `test`：启动 MySQL 8.4 service（数据库 `mini_oj_test`），预拉取两个判题镜像后运行 `./mvnw -B "-Doj.docker.it=true" test`（含 5 个真实容器测试）；
- `judge-e2e`：依赖 `test`，启动 MySQL 8.4 service（数据库 `mini_oj`），拉取判题镜像、打包并启动应用，然后运行 `bash scripts/judge-demo.sh`；失败时上传应用日志。

## 目录结构

```
mini-oj/
├── .github/workflows/ci.yml        # GitHub Actions：测试 + Docker 判题 E2E
├── docs/
│   └── design.md                   # 系统设计文档
├── scripts/
│   ├── db-local.ps1                # Windows 本地启动 MySQL 8.4（端口 33306）
│   └── judge-demo.sh               # 8 场景判题端到端脚本
├── docker-compose.yml              # MySQL 8.4（端口 33306）
├── mvnw / mvnw.cmd / .mvn/         # Maven Wrapper
├── pom.xml
├── src/main/java/com/example/minioj/
│   ├── MiniOjApplication.java
│   ├── auth/ config/ judge/ leaderboard/ problem/ submission/ user/
│   └── web/（含 admin/、api/、dto/）
├── src/main/resources/
│   ├── application.yml
│   ├── schema.sql
│   ├── static/（css/js）
│   └── templates/（登录、注册、题目、提交、排行榜、管理后台）
└── src/test/java/com/example/minioj/
```

## 设计文档

更详细的数据模型、接口说明、并发一致性与判定规则见 [docs/design.md](docs/design.md)。

## 已知限制

- 不支持代码重判；修改题目测试点不会重新判定历史提交。
- 内存使用量当前未从容器中采集，`memoryKB` 保留为 0；耗时按墙钟时间记录。
- 仅支持 Java 17 与 Python 3 两种语言，语言时间系数均为 2.0。
- 未实现 HTTPS、验证码、审计日志等公网部署防护能力；限流（登录/注册按 IP + 提交按用户速率/排队数）均为单实例内存计数，多实例部署不共享配额。
- “我的提交”列表（`/submissions`）与题目详情页“我的提交”均按 `id DESC` 最多返回最近 200 条（已补 `(user_id, id)`、`(problem_id, user_id, id)` 索引避免 filesort）；提交详情中的 `case_no` 是用例按后台 `order_no` 升序排列后的 1..N 位置序号，不直接等于后台 `order_no`。
- Docker 隔离为容器级隔离，仅适合本地或私有可信环境。
- 排行榜只统计 `USER` 角色用户，管理员不计入排名；`通过题数`、`首次 AC 时间`、`总提交数`均只统计 `is_public=1` 且未删除题目上的提交。
- 运行容器以非 root 用户运行且 `/workspace` 只读；代码运行期间需要写文件时只能使用 `/tmp`（内存文件系统，容器结束后丢弃），不能依赖在源码目录创建文件。
- 前端使用 Thymeleaf + 原生 JS，未引入前端工程化构建链。
