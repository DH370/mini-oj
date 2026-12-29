# MiniOJ 系统设计文档

## 1. 概述

MiniOJ 是一个单体架构的在线判题系统：用户提交 Java 17 或 Python 3 代码后，后台 Worker 在 Docker 容器中完成编译与逐用例运行，并返回判定结果。系统同时提供题库、提交记录、排行榜以及管理员后台。

设计重点：

- 以 MySQL 提交表作为队列，通过 `FOR UPDATE SKIP LOCKED` 实现多 Worker 并发安全领取；
- 通过 `judge_token` 围栏条件更新与心跳/超时回收机制，保证迟到或重复 Worker 的结果不会覆盖最终结果（结果最多生效一次；若原 Worker 仍存活，极端情况下用户代码可能被重复执行，容器与回写互不覆盖）；
- 使用 Docker 容器对用户代码进行基础资源隔离，并显式判定 AC / WA / CE / RE / TLE / MLE / OLE / SE；
- 不引入微服务、消息队列、Redis 等额外中间件，保持单体应用可本地运行、易于部署。

## 2. 非目标

- 不做竞赛模式、题解社区、课程/班级管理、AI 相关功能；
- 不拆分微服务，不接入消息队列或多判题机集群；
- 不做复杂前端，前端采用 Thymeleaf + 原生 JS；
- 不宣称生产级安全：Docker 共享宿主内核，仅用于本地或私有可信环境；
- 不复制任何开源项目源码。

## 3. 约束与假设

- JDK 17、Maven Wrapper、MySQL 8.4、Docker（含 `eclipse-temurin:17-jdk` 与 `python:3.12-slim` 镜像）。
- Web 与判题 Worker 运行在同一个 Spring Boot 应用中，通过 `oj.judge.enabled` 控制 Worker 开关；也可以单独启动带 Worker 的实例。
- 应用通过宿主机的 `docker` CLI 启动判题容器，运行应用的进程 PATH 中需要能找到 `docker`。

## 4. 技术栈

- Java 17、Spring Boot 3.5.x（Web / Security / Validation / Thymeleaf）、MyBatis-Plus 3.5.x、MySQL 8.4
- Maven Wrapper、Docker CLI
- 测试：JUnit 5、Spring Boot Test、Mockito；GitHub Actions CI（含 MySQL service container）
- 判题镜像：`eclipse-temurin:17-jdk`（Java）、`python:3.12-slim`（Python）

## 5. 系统架构

```
Browser (Thymeleaf pages + vanilla JS polling)
        │ HTTP
        ▼
Spring Boot App（单体）
 ├─ Web/API 层：认证、题目、提交、管理
 ├─ 判题调度：PENDING 领取 → 执行 → 写结果（可开关）
 └─ DockerRunner：调用 docker CLI 启动沙箱容器
        │
        ├── MySQL 8.4
        └── Docker 沙箱容器（每次编译/运行独立容器）
```

关键技术决策：

| 决策点 | 选择 | 说明 |
| --- | --- | --- |
| 代码执行隔离 | Docker CLI + 资源限制参数 | 不依赖第三方服务，便于本地部署；不依赖 Judge0 等外部系统 |
| 异步队列 | MySQL 提交表 + 原子领取（`SELECT ... FOR UPDATE SKIP LOCKED`） | 不引入额外中间件，领取的正确性容易验证 |
| 判题进程形态 | 与 Web 同一 Spring Boot 应用，`oj.judge.enabled` 控制后台 Worker | 可单独以该开关启动第二个实例 |
| 前端 | Thymeleaf 服务端页面 + 少量原生 JS 轮询 | 将重点放在后端 |
| 认证 | Spring Security 会话登录（BCrypt 哈希） | 简单可靠 |
| 数据库 | MySQL 8.4 + MyBatis-Plus 3.5.x | 事务与行锁能力满足队列领取需求 |

## 6. 数据模型（MySQL）

- `users(id, username UNIQUE, password_hash, role[USER|ADMIN], created_at)`
- `problems(id, title, description MEDIUMTEXT, difficulty[EASY|MEDIUM|HARD], time_limit_ms INT, memory_limit_mb INT, is_public BOOL, is_deleted BOOL, created_at, updated_at)`
- `test_cases(id, problem_id, input MEDIUMTEXT, expected_output MEDIUMTEXT, is_sample BOOL, order_no INT)`，索引 `problem_id`；隐藏用例不返回给普通用户
- `submissions(id, problem_id, user_id, language[JAVA|PYTHON], source_code MEDIUMTEXT, status[PENDING|JUDGING|FINISHED], result[AC|WA|TLE|MLE|CE|RE|OLE|SE] NULL, passed_cases INT, total_cases INT, time_used_ms INT, memory_used_kb INT, compile_output TEXT, judge_token VARCHAR(36), judge_heartbeat_at, started_at, finished_at, created_at)`；索引 `(status, id)`、`(problem_id, created_at)`、`(user_id, created_at)`
- `submission_cases(id, submission_id, case_no INT, status VARCHAR(16), time_ms INT, memory_kb INT, output_preview VARCHAR(500) NULL)`；只记录已执行的用例

初始化：`schema.sql` 建表；`DataInitializer` 写入默认管理员与示例题目。管理员首次创建时使用 `OJ_ADMIN_PASSWORD`（默认 `admin123`）作为初始密码；若 `admin` 已存在、配置的密码不是默认值且与当前哈希不匹配，启动时更新管理员密码。测试点表对 `(problem_id, order_no)` 建唯一约束。

## 7. 页面与接口

页面（Thymeleaf）：

- `/login`、`/register`
- `/` 题目列表（公开题）、`/problems/{id}` 题目详情（题面、样例、代码编辑框、提交按钮、我的提交）
- `/submissions` 我的提交、`/submissions/{id}` 提交详情（判题中自动轮询刷新）
- `/admin/problems` 题目管理、`/admin/problems/{id}` 测试点管理
- `/leaderboard` 排行榜

JSON 接口（供页面 JS 调用）：

- `POST /api/submissions`：`{problemId, language, sourceCode}` → `{id}`；需登录，CSRF 保护
- `GET /api/submissions/{id}`：本人或管理员可见，返回状态、结果、各用例状态（隐藏用例只返回状态与耗时，不返回输入/期望输出）

未登录或会话过期访问 `/api/**` 时返回 HTTP 401 与 JSON `{"message":"未登录或会话已过期"}`；页面请求仍重定向到 `/login`，带 `expired` 参数时登录页显示“登录已过期，请重新登录”。提交接口的业务/参数错误返回 4xx JSON `{"message": 中文原因}`，非本人访问他人提交的 API 请求返回 403 JSON `{"message":"无权查看该提交"}`。提交详情页的判题轮询在前端检测到 401 后停止并跳转登录。

权限：匿名可看公开题与样例；USER 可提交、看自己的提交；ADMIN 管理题目/测试点、可看所有提交。

防护：POST `/login` 与 POST `/register` 按客户端 IP 做 60 秒固定窗口限流（默认每分钟 10 / 5 次，可用 `oj.rate-limit.*` 配置或关闭），超限返回 HTTP 429 纯文本；其他接口未做限流。

## 8. 判题流程

1. 提交写入 `submissions`，`status=PENDING`。
2. Worker 循环（默认 2 个线程）原子领取：`SELECT id FROM submissions WHERE status='PENDING' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`，事务以 `READ_COMMITTED` 隔离级别执行以避免状态索引上的间隙锁死锁，事务内改为 `JUDGING` 并写 `judge_token`、`started_at`。
3. 崩溃恢复：Worker 判题期间定期刷新 `judge_heartbeat_at`；心跳超过 `oj.judge.stale-timeout-ms`（默认 60 秒，按毫秒精度比较，不截断为秒）未更新的 `JUDGING` 提交，若 `attempt_count` 未达 `oj.judge.max-attempts`（默认 3）会被重置为 `PENDING` 重试，达到上限则直接置为 `FINISHED` + `SE` 不再重跑。应用关闭时调度器先停止领取并等待线程池 5 秒，随后中断 Worker；被中断的 Worker 不写回 `FINISHED`/`SE`，提交保持 `JUDGING` 交由超时恢复重新处理。
4. 准备临时目录 `{oj.judge.work-dir}/{submissionId}-{judge_token}/`，写入 `Main.java` 或 `main.py`；在 POSIX 文件系统上编译阶段目录设为 `0773`、源文件 `0644`，编译结束目录收紧为 `0755`、文件设为 `0644`；非 POSIX 共享挂载不修改权限。随后 bind mount 到容器 `/workspace`。
5. 编译阶段（限时 15s，不联网）：
   - 编译容器使用 `--user 65534:65534`、`--ulimit nofile=256:256`、`--read-only`、`--tmpfs /tmp:rw,noexec,nosuid,size=64m,mode=1777`、`--cap-drop ALL`、`--security-opt no-new-privileges`，同一判题目录以 `:/workspace:rw` 挂载（仅编译容器可写，用于输出 `Main.class`）。
   - Java：`javac -encoding UTF-8 Main.java`；Python：`python3 -c "compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')"`（只做语法检查，不产生 `__pycache__`）；编译失败或超时 → 整体 CE，保留编译输出（截断），Docker 基础设施错误 → SE。
6. 逐个执行测试点（按 `order_no`）：
   - Java：`java -Xmx{heapLimit}M -cp /workspace Main`（`heapLimit = max(64, floor(memory_limit_mb × 0.6))`，为 JVM 非堆内存留出余量）；Python：`python3 -B main.py`。
   - 运行容器包含 `--network none`、`--memory {limit}m --memory-swap {limit}m`、`--cpus 1`、`--pids-limit 64`、`--user 65534:65534`、`--ulimit nofile=256:256`、`--read-only`、`--tmpfs /tmp:rw,noexec,nosuid,size=64m,mode=1777`、`--cap-drop ALL`、`--security-opt no-new-privileges`，判题目录以 `:/workspace:ro` **只读**挂载；程序只能写 `/tmp`。容器用后 `docker rm -f`。
   - 超时：watchdog 在 `ceil(time_limit_ms × 语言系数)` 到期后设置 TIMEOUT 并 `docker kill`，之后每 500ms 重试；Worker 对 `docker run` 进程的最长等待时间为该时限加 `oj.judge.run-termination-grace-ms`（默认 5000ms），仍未退出时强制销毁宿主进程并继续后续清理，避免判题线程无限阻塞。OLE 与 TIMEOUT 分别用独立标志记录，即使 TIMEOUT 先触发，后续输出超限仍判 OLE（OLE 优先级更高）。
   - 输出上限由监督程序边读边累计，超过 1 MiB 立即异步终止容器并判 OLE；stderr 只保留前 64 KiB 用于错误识别。
   - 遇到第一个非 AC 的用例即停止，后续用例不写入明细；全部通过则整体为 AC。
7. 结束时写回提交整体结果、通过用例数、总耗时、最大内存、`finished_at`。

安全边界：Docker 默认共享宿主内核，本沙箱是资源与基本隔离层面的基线，不是对抗强攻击者或多租户公网部署的安全边界；仅用于本地或私有演示。当前容器以非 root 用户运行、工作目录只读、仅 `/tmp` 为受限大小的可写 tmpfs；未实现自定义 seccomp 策略、系统调用过滤或 gVisor/nsjail 等强化方案。

## 9. 并发与一致性

- 领取使用 `FOR UPDATE SKIP LOCKED`，并以 `WHERE status='PENDING'` 条件更新为 `JUDGING`，保证同一提交只被一个 Worker 执行。
- 提交接口不设幂等键；重复点击会产生多条提交，属于预期行为。
- 每次领取生成新的 `judge_token`（UUID），`attempt_count` 加 1。Worker 判题期间每 10 秒刷新 `judge_heartbeat_at`；仅当 `status='JUDGING'` 且心跳超过 `stale-timeout-ms`（默认 60 秒）未更新时，才进入恢复流程（未超限重置为 `PENDING`，超限置为 `FINISHED`/`SE`）。
- 所有结果回写使用条件更新 `UPDATE submissions SET ... WHERE id=? AND status='JUDGING' AND judge_token=?`，更新 0 行则丢弃本次结果（被接手或重置的旧 Worker 不会覆盖新结果）。容器名包含 submissionId 与 token，避免新旧尝试冲突。
- 题目测试点编辑并发：新增/修改/删除/恢复测试点前对题目行执行 `SELECT ... FOR UPDATE`，并依赖 `(problem_id, order_no)` 唯一约束；删除测试点前在持锁事务内检查剩余数量，因此即使并发删除最后两个测试点也至少保留一个；没有测试点的题目不允许恢复为可用。
- 测试覆盖：崩溃后恢复、旧 token 回写失败、多 Worker 并发领取互不重复、测试点顺序号唯一、并发删除最后两个测试点仍保留一个、停机中断不写回失败结果、毫秒级 stale 阈值不截断。

## 10. 判定规则

单用例判定优先级（结合退出码、`OOMKilled` 标记与监督终止信号综合判定）：

1. 基础设施错误（Docker/系统异常）→ SE
2. 输出超过 1 MiB 上限而主动 kill → OLE
3. 超时 kill → TLE
4. OOM Kill，或退出码非 0 且为 137 / stderr 出现 `OutOfMemoryError` 或 `MemoryError` → MLE（退出码为 0 时 stderr 关键词不触发 MLE）
5. 其余非零退出 → RE
6. 退出码 0 时输出匹配 → AC、否则 WA

编译失败 → CE（编译容器自身执行失败如退出码 125/127 且为 Docker 错误时判 SE）。

终止原因由 OLE 与 TIMEOUT 两个独立原子标志分别记录：一旦触发 OLE 即为 OLE，即使 TIMEOUT 已先触发或后续超时重试也不会将其覆盖。强制收敛只影响宿主进程何时被 `Process.destroyForcibly()`，不改变已判定的优先级。所有 `docker run` 均带 `--pull never` 禁止判题阶段隐式拉镜像。

输出比较规则：统一 `\r\n`→`\n`；逐行去掉行尾空格/制表符；去掉末尾空行；其余精确比较。不忽略行首空白、行内空白与行中间的空白行。

内存与限制语义：

- `memory_limit_mb` 是判题容器总内存上限，容器参数 `--memory={L}m --memory-swap={L}m`；
- Java 运行时设置 `-Xmx=max(64, floor(L × 0.6))M`（元空间、线程栈、代码缓存等非堆内存需要余量），Python 不加运行时参数；
- 语言时间系数默认：Java ×2.0，Python ×2.0；实际时间限制 = `ceil(time_limit_ms × 系数)`，墙钟耗时包含 `docker run` 容器启动开销；管理员题目 `time_limit_ms` 范围为 500–10000 ms，`memory_limit_mb` 为 128–1024 MB（避免过小限额使 Java 在容器启动开销下必判 TLE 或堆预留无空间）；
- 内存使用量当前未从容器中采集，`memory_used_kb` 字段保留为 0。

## 11. 排行榜

只统计 `USER` 角色，以及 `is_public=1` 且 `is_deleted=0` 的题目上的提交；同一用户同一题的多次 AC 只计一次；排序规则为“通过题目数（去重）降序 → 总提交次数升序 → 首次 AC 时间升序”。其中 `通过题数`、`首次 AC 时间` 和 `总提交数` 使用同一题目范围，私有题或已软删除题上的提交不计入任何一项；管理员不计入排名。展示列：名次、用户名、通过题数、总提交数。用 SQL 聚合实现，不建汇总表。

## 12. 题目与测试点编辑/删除

题目采用软删除（`problems.is_deleted=1`）：列表隐藏，历史提交详情仍可查看，但题目不可见时详情页只显示纯文本标题、不提供跳转链接（管理员仍可访问）。软删除题目可在后台通过“恢复”按钮取消删除（`POST /admin/problems/{id}/restore` 清除 `is_deleted`）；恢复时会锁题目行并检查至少还有 1 个测试点，否则拒绝并提示。测试点采用硬删除，`submission_cases` 只存 `case_no` 与结果，不引用测试点表。测试点新增/修改前校验同一题目的 `order_no` 不重复，并在事务中锁题目行；单个测试点的输入与期望输出均限制不超过 1,000,000 字符。编辑或删除测试点不会自动重判历史提交，历史结果保留为当时结果；重判功能不在当前范围内。管理员保存题目时至少需要 1 个测试点，删除最后一个测试点的并发请求会被串行化拒绝。

## 13. 参考资料

以下开源项目仅作为架构参考：

- Judge0：<https://github.com/judge0/judge0>
- go-judge：<https://github.com/criyle/go-judge>
- HUSTOJ：<https://github.com/zhblue/hustoj>
- 青岛大学 OnlineJudge：<https://github.com/QingdaoU/OnlineJudge>
