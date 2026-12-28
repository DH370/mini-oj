# MiniOJ 在线判题系统

MiniOJ 是一个基于 Spring Boot 的在线判题系统（Online Judge）：用户注册登录后可以浏览题目、提交 Java / Python 代码，后台 Worker 在 Docker 容器中编译并逐用例运行代码，返回 AC / WA / TLE / MLE / CE / RE / OLE / SE 等判定结果，并提供提交记录查询与排行榜。


> 当前验证状态：核心功能与 59 个自动化测试已完成（57 个通过、2 个 Docker 真容器测试默认跳过；以 `-Doj.docker.it=true` 启用后 2/2 通过）。已在本机 Windows 11 + Docker Desktop 4.103.0（WSL 2）+ MySQL 8.4 上跑通 Docker 真容器判题路径与 `scripts/judge-demo.sh` 端到端演示（8/8 场景通过：Java AC / Python AC / Java WA / Java CE / Python RE / Python TLE / Python MLE / Python OLE）。GitHub Actions 工作流尚未在 Actions 上实际执行（仓库未推送），详见「演示材料」「测试说明」「已知限制」。

## 功能清单

- 用户注册 / 登录 / 退出：Spring Security 表单登录，BCrypt 存储密码，CSRF 防护。
- 角色：`USER` 普通用户、`ADMIN` 管理员；管理员可管理题目与测试点。
- 题目：公开题目列表、题目详情（样例输入输出）、代码提交表单。
- 管理后台 `/admin/problems`：题目新增、编辑、删除（软删除）；测试点新增、编辑、删除（支持标记样例 / 隐藏）。
- 异步判题：提交后进入 `PENDING` 队列，后台线程池领取并判题，前端通过轮询 API 获取状态。
- 判题引擎：Docker 容器隔离编译与运行（Java / Python），支持 8 种结果码与判定优先级。
- 提交记录：我的提交列表、提交详情（逐用例状态、编译输出、样例输出预览）。
- 排行榜：去重 AC 题数、总提交数、首次 AC 时间排序。
- 工程化：GitHub Actions CI（单元/集成测试 + Docker 判题端到端演示）、本地 MySQL 启动脚本、中文 README。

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
浏览器 (Thymeleaf 页面 + 少量 JS 轮询)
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
- `config/`：`SecurityConfig`、`DataInitializer`（初始化 admin 账号与两道示例题）
- `problem/`：题目实体、表单、Mapper、`ProblemService`、测试点
- `submission/`：提交实体、`SubmissionService`、`SubmissionCoordinator`、Mapper（含原子领取 SQL）
- `judge/`：`JudgeScheduler`、`JudgeWorker`、`DockerCodeRunner`、`DockerCommandBuilder`、`OutputComparator`、`VerdictDecider`、`Verdict`、`Termination`、`Language`
- `leaderboard/`：`LeaderboardMapper`、`LeaderboardService`
- `web/`：页面 Controller、`web/admin/`、`web/api/`

## 判题流程与判定优先级

1. 用户提交代码，`submissions` 写入一行 `status = PENDING`。
2. `JudgeScheduler` 以固定间隔（默认 1 秒）轮询，最多并发 `oj.judge.threads`（默认 2）个 Worker。
3. 领取任务使用 `SELECT id FROM submissions WHERE status = 'PENDING' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`，随后条件更新为 `JUDGING`，并写入随机 UUID `judge_token`（`status = 'PENDING'` 作为条件）。多个实例并发领取时由 `SKIP LOCKED` 避免争抢同一行。
4. Worker 启动心跳线程，每 10 秒执行 `UPDATE ... SET judge_heartbeat_at = NOW(3) WHERE id = ? AND status = 'JUDGING' AND judge_token = ?`。
5. 编译阶段：Java 使用 `javac -encoding UTF-8 Main.java`，Python 使用 `python3 -m py_compile main.py`，编译超时 15 秒；编译输出截断到 16384 字符。
6. 运行阶段：按测试点顺序逐条执行，每个测试点一个容器；遇到第一个非 AC 的结果即停止后续用例；全部通过则整体为 AC。
7. 结果落库使用 `WHERE status = 'JUDGING' AND judge_token = ?` 的条件更新，只有更新成功才写入逐用例记录；超时 Worker 的迟到结果会被丢弃。
8. 恢复机制：每 30 秒扫描 `status = 'JUDGING' 且心跳超过 60 秒` 的提交，重置为 `PENDING` 并清空 token，等待重新领取。

### 判定优先级（`VerdictDecider`）

1. Docker 不可用 / 容器执行基础设施错误 → `SE`
2. 输出超限 → `OLE`
3. 超时（墙钟时间超过 `ceil(时间限制 × 语言时间系数)`）→ `TLE`
4. 容器被 OOM Kill、退出码 137、stderr 含 `OutOfMemoryError` 或 `MemoryError` → `MLE`
5. 退出码非 0 → `RE`
6. 输出标准化后与期望一致 → `AC`
7. 其他非零退出情况 → `WA`（运行正常结束但输出不一致）

### 结果码表

| 结果码 | 含义 |
| --- | --- |
| AC | Accepted，全部测试点通过 |
| WA | Wrong Answer，运行正常结束但输出与期望不一致 |
| TLE | Time Limit Exceeded，超过时间限制 |
| MLE | Memory Limit Exceeded，超出内存限制（OOM Kill / 退出码 137 / 堆或 Python 内存错误） |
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

`PENDING`（排队中）→ `JUDGING`（判题中）→ `FINISHED`（完成）；超时心跳丢失的 `JUDGING` 会被回收回 `PENDING`。

## 语言与时间 / 内存规则

| 项 | 规则 |
| --- | --- |
| 支持语言 | `JAVA`（`eclipse-temurin:17-jdk`，入口类 `Main`，`Main.java`）；`PYTHON`（`python:3.12-slim`，`main.py`） |
| 时间限制 | 按题目 `time_limit_ms` × 语言时间系数（Java、Python 均为 `2.0`），向上取整 |
| 内存上限 | 运行容器 `--memory {limit}m --memory-swap {limit}m`（禁用 swap 扩张） |
| Java 堆 | `-Xmx` 为 `max(64, floor(memoryLimitMb × 0.6))` MB，并带 `-XX:-UsePerfData` |
| 输出上限 | stdout + stderr 合计 1 MiB（1048576 字节），超出后终止容器并判 OLE |
| 编译超时 | 15 秒 |
| 心跳 / 恢复 | 心跳间隔 10 秒；超过 60 秒未心跳回收；恢复扫描间隔 30 秒 |
| 编译输出上限 | 16384 字符（超出截断） |
| 样例输出预览 | 仅样例测试点保留 stdout 预览，截断到 500 字符；隐藏用例不保存输出 |

### 沙箱的容器级隔离参数

运行容器（`DockerCommandBuilder.runArgs`）：

- `--network none`：无网络；
- `--memory {limit}m --memory-swap {limit}m`：内存与 swap 双重限制；
- `--cpus 1`、`--pids-limit 64`：限制 CPU 与进程数；
- `--read-only`：根文件系统只读，`--tmpfs /tmp:rw,noexec,nosuid,size=64m`；
- 仅将本次判题目录挂载到 `/workspace`；
- `--cap-drop ALL`、`--security-opt no-new-privileges`；
- 容器名包含提交 ID 与随机 `judge_token`（`oj-run-{submissionId}-{token}-{caseNo}`）；判题结束会 `docker rm -f` 清理容器，并删除工作目录。

编译容器（`DockerCommandBuilder.compileArgs`）：`--rm`、`--network none`、`--memory 512m`、`--cpus 1`、`--pids-limit 64`，挂载同一判题目录到 `/workspace`，编译超时会 `docker kill`。

### 安全边界声明

Docker 容器与宿主机**共享内核**，上述参数是容器级隔离与资源限制，不是强隔离的虚拟机或专业沙箱；本项目也未实现 seccomp 自定义策略、系统调用过滤或 cgroup 之外的额外安全加固。**仅建议在本地或私有可信环境演示，不要把判题服务直接暴露给不受信任的公网代码提交者。** 本项目不宣称「生产级安全」。

## 快速开始

前置条件：

- JDK 17（`java -version` 为 17）
- MySQL 8.4（本地安装，或通过 Docker 启动）
- 若要在本机实际判题：Docker Desktop / Docker Engine 可用（用于编译和运行 Java、Python 提交）

### 启动数据库

方式 A：有 Docker 时：

```bash
docker compose up -d mysql
```

`docker-compose.yml` 会启动 `mysql:8.4` 容器并映射到宿主机端口 `33306`，数据库名 `mini_oj`，root 空密码。

方式 B：不使用 Docker，直接使用本机安装的 MySQL 8.4（Windows，默认路径 `C:\Program Files\MySQL\MySQL Server 8.4`）：

```powershell
& '.\scripts\db-local.ps1' start
# 停止（由本脚本启动的实例）
& '.\scripts\db-local.ps1' stop
```

脚本会把 MySQL 数据放在仓库内 `data/mysql/`，同样监听 `33306`。

### 启动应用

```bash
# Windows
.\mvnw.cmd spring-boot:run

# macOS / Linux
./mvnw spring-boot:run
```

启动后访问 <http://localhost:8080>。首次启动会自动建表（`src/main/resources/schema.sql`）并初始化：

- 管理员账号 `admin / admin123`（仅用于本地演示，可通过环境变量 `OJ_ADMIN_PASSWORD` 覆盖初始密码）；普通用户请通过 `/register` 注册；
- 两道示例题：`A+B Problem`、`最大值`，各带 1 个样例测试点和 1 个隐藏测试点。

### 判题演示脚本（需要 Docker）

在应用已启动、Docker Desktop / Engine 可用且本机已可拉取 `eclipse-temurin:17-jdk`、`python:3.12-slim` 两个镜像的前提下：

```bash
BASE_URL=http://127.0.0.1:8080 bash scripts/judge-demo.sh
```

脚本会注册演示用户、登录、向 A+B Problem 提交一组 Java / Python 代码，并轮询结果断言 8 个场景：Java AC、Python AC、Java WA、Java CE、Python RE、Python TLE、Python MLE、Python OLE。

> 注意：运行应用的 JVM 进程 PATH 中需要能找到 `docker` 命令（Windows 下 Docker Desktop 安装后通常为 `C:\Program Files\Docker\Docker\resources\bin`）；找不到时提交会被判为 `SE`（不会伪装成通过）。判题使用的镜像需要提前拉好（Docker Hub 访问受限时可使用可用镜像源拉取后再 `docker tag` 成 `eclipse-temurin:17-jdk` 与 `python:3.12-slim`）。脚本内用 `python3` 解析 JSON，Windows Git Bash 中请确保 `python3` 可调用。

## 环境变量

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `OJ_PORT` | `8080` | HTTP 端口 |
| `OJ_DB_HOST` | `127.0.0.1` | MySQL 主机 |
| `OJ_DB_PORT` | `33306` | MySQL 端口 |
| `OJ_DB_NAME` | `mini_oj` | 数据库名（`createDatabaseIfNotExist=true` 会自动创建） |
| `OJ_DB_USERNAME` | `root` | MySQL 用户名 |
| `OJ_DB_PASSWORD` | 空 | MySQL 密码 |
| `OJ_ADMIN_PASSWORD` | `admin123` | 首次初始化 `admin` 账号时使用的密码 |
| `OJ_JUDGE_ENABLED` | `true` | 是否启用后台判题调度器 |
| `OJ_TEST_DB_PORT` | `33306` | 测试 profile（`application-test.yml`）连接的 MySQL 端口，测试库名固定为 `mini_oj_test` |

其他判题参数通过 Spring 配置项 `oj.judge.*` 覆盖（默认值见 `JudgeProperties`）：`threads=2`、`poll-interval-ms=1000`、`recovery-interval-ms=30000`、`heartbeat-interval-ms=10000`、`docker-bin=docker`、`work-dir=./data/judge`、`compile-timeout-seconds=15`、`output-limit-bytes=1048576`、`compile-output-limit-chars=16384`。例如：

```bash
java -jar target/mini-oj-0.0.1-SNAPSHOT.jar --oj.judge.threads=4
```

## 测试说明

测试使用真实 MySQL 测试库 `mini_oj_test`（不是内存数据库），运行前需先启动 MySQL（见上）：

```bash
# 默认连接 127.0.0.1:33306，测试库 mini_oj_test（自动创建）
./mvnw test

# CI 或自定义端口时
OJ_TEST_DB_PORT=3306 ./mvnw test
```

当前测试规模（本机 Windows + MySQL 8.4 实测）：

- 默认合计 **59** 个测试：57 个通过、2 个跳过；
- 跳过的是 `DockerCodeRunnerDockerTest`：仅当传入 `-Doj.docker.it=true` 且本机 Docker 可用时才会运行，用于验证真实容器的 Java / Python 编译与运行；本机启用后实测 `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`（2/2 通过）；
- 主要测试类：`OutputComparatorTest`（9）、`VerdictDeciderTest`（9）、`AuthIntegrationTest`（5）、`ProblemAdminIntegrationTest`（8）、`SubmissionApiIntegrationTest`（6）、`SubmissionCoordinatorIntegrationTest`（5）、`DockerCommandBuilderTest`（4）、`JudgeWorkerIntegrationTest`（8）、`LeaderboardIntegrationTest`（2）、`MiniOjApplicationTests`（1）、`DockerCodeRunnerDockerTest`（2，默认跳过）。

真容器测试（需要 Docker）：

```bash
./mvnw -Dtest=DockerCodeRunnerDockerTest -Doj.docker.it=true test
```

本机实测：`DockerCodeRunnerDockerTest` 2/2 通过。判题端到端演示（需要运行中的应用 + Docker）：

```bash
bash scripts/judge-demo.sh
```

本机实测：8/8 场景全部通过（`PASS=8 FAIL=0`）。

### 测试覆盖的关键点

- 输出比较与判定优先级（含 Docker 错误、超时、OOM、编译失败等）；
- 题目 / 测试点管理、权限与校验（至少一个测试点、软删除等）；
- 提交创建、归属校验、我的提交列表与详情；
- 原子领取、心跳、超时回收、Token 围栏条件更新（迟到 Worker 结果被丢弃）；
- Worker 逐用例判定、样例预览、编译输出截断；
- 排行榜去重 AC 与排序 tie-breaker。

## CI 说明

`.github/workflows/ci.yml` 包含两个 Job：

1. **`test`**：`ubuntu-latest`，启动 `mysql:8.4` service（数据库 `mini_oj_test`，端口映射 `3306:3306`），设置 `OJ_TEST_DB_PORT=3306`，执行 `./mvnw -B test`。
2. **`judge-e2e`**（依赖 `test`）：启动 `mysql:8.4` service（数据库 `mini_oj`，映射 `33306:3306`），设置 `OJ_DB_PORT=33306`；拉取 `eclipse-temurin:17-jdk` 与 `python:3.12-slim` 镜像，打包 jar，后台启动应用并轮询 `http://127.0.0.1:8080/` 就绪，随后运行 `bash scripts/judge-demo.sh`；失败时上传 `app.log`。

当前本地仓库未配置 Git 远端，CI 工作流**尚未在 GitHub Actions 上实际执行过**；推送到 GitHub 后即可在 Actions 页面查看真实结果。

## 演示材料


- 本机（Windows 11 + Docker Desktop 4.103.0 + MySQL 8.4）已完成：注册登录、题目页提交、真实容器判题的 8 场景端到端脚本（`scripts/judge-demo.sh`，`PASS=8 FAIL=0`）；此前无 Docker 时的页面与队列冒烟结果见 SDD 记录。

## 目录结构

```
mini-oj/
├── .github/workflows/ci.yml        # GitHub Actions：测试 + Docker 判题 E2E
├── docs/superpowers/               # 设计文档与实施计划
│   ├── specs/2026-12-28-online-judge-design.md
│   └── plans/2026-12-28-online-judge-implementation.md
├── scripts/
│   ├── db-local.ps1               # Windows 本地启动 MySQL 8.4（端口 33306）
│   └── judge-demo.sh              # 8 场景判题端到端脚本（需要 Docker）
├── docker-compose.yml             # mysql:8.4（端口 33306）
├── mvnw / mvnw.cmd / .mvn/        # Maven Wrapper
├── pom.xml
├── src/main/java/com/example/minioj/
│   ├── MiniOjApplication.java
│   ├── auth/  config/  judge/  leaderboard/  problem/  submission/  user/
│   └── web/（含 admin/、api/、dto/）
├── src/main/resources/
│   ├── application.yml
│   ├── schema.sql
│   ├── static/（css/js）
│   └── templates/（登录、注册、题目、提交、排行榜、管理后台）
└── src/test/java/com/example/minioj/  # 11 个测试类
```

## 已知限制

- **Docker 真容器与端到端已完成本机验证，但 GitHub Actions 尚未在线上执行**：本机 Windows 11 + Docker Desktop 4.103.0（WSL 2）下 `DockerCodeRunnerDockerTest` 2/2 通过、`scripts/judge-demo.sh` 8/8 通过；但 `CI` workflow 尚未在 GitHub Actions 中运行（仓库未推送）。另外，在没有 Docker 或 JVM 进程 PATH 中找不到 `docker` 的环境下，提交会被 Worker 领取并结束为 `SE`（`compile_output` 报告无法启动 docker），不会伪装成通过。
- 不支持代码重判；修改题目测试点不会重新判定历史提交。
- 未实现公开部署相关能力：没有 HTTPS/TLS 终止、限流、验证码、IP 黑名单、审计日志等。
- 内存使用量（`memoryKB`）当前未从容器中采集，字段保留为 0；耗时按墙钟时间记录。
- 判题使用 Docker 共享内核隔离，仅适合本地或私有演示，不能直接作为公网不受信任代码的运行环境。
- 排行榜只统计 `USER` 角色用户；管理员不计入排名。
- 仅支持 Java / Python 两种语言；语言时间系数均为 2.0。
- 前端使用 Thymeleaf + 原生 JS，未引入前端工程化构建链。

## 后续可扩展方向

- 代码重判与题目测试点版本管理；
- 从 `docker stats` / OCI inspect 采集真实内存占用；
- 判题结果死信处理、指标（Micrometer）与可视化；
- Redis 队列 / 多机部署、限流与验证码；
- 支持更多语言、交互式题目、Special Judge；
- 使用 seccomp / 独立容器运行时强化沙箱隔离。

