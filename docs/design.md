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
- `test_cases(id, problem_id, input MEDIUMTEXT, expected_output MEDIUMTEXT, is_sample BOOL, order_no INT)`，索引 `problem_id`，唯一约束 `(problem_id, order_no)`；隐藏用例不返回给普通用户
- `submissions(id, problem_id, user_id, language[JAVA|PYTHON], source_code MEDIUMTEXT, status[PENDING|JUDGING|FINISHED], result[AC|WA|TLE|MLE|CE|RE|OLE|SE] NULL, passed_cases INT, total_cases INT, time_used_ms INT, memory_used_kb INT, compile_output TEXT, judge_token VARCHAR(36), judge_heartbeat_at, attempt_count INT DEFAULT 0, started_at, finished_at, created_at)`；索引 `(status, id)`、`(problem_id, created_at)`、`(user_id, created_at)`、`(user_id, id)`、`(problem_id, user_id, id)`
- `submission_cases(id, submission_id, case_no INT, status VARCHAR(16), time_ms INT, memory_kb INT, output_preview VARCHAR(500) NULL)`；只记录已执行的用例，唯一约束 `UNIQUE(submission_id, case_no)`。`case_no` 是按测试点 `order_no`（再按 `id`）升序排列后从 1 连续编号的位置序号，不一定等于后台 `order_no`。

初始化：`schema.sql` 负责 `CREATE TABLE IF NOT EXISTS` 建表（含完整索引/唯一键定义）；老库缺失列与索引由 `SchemaMigration`（`ApplicationRunner`，早于 `DataInitializer`）在启动时检查 `information_schema` 后幂等执行 `ALTER TABLE`，多实例并发撞 1060/1061（Duplicate column/key）自动跳过，加唯一约束前预检重复分组并在有脏数据时抛出含重复样例的明确中文错误（不做静默删数据）。`DataInitializer`（非事务外层，自动提交 admin 写入/更新）确保 admin 存在（并发插入撞唯一键捕获 `DuplicateKeyException` 跳过），随后调用 `ExampleProblemSeeder.seedIfEmpty()`（独立 `READ_COMMITTED` 事务，`SELECT ... FOR UPDATE` 锁已提交的 admin 行再检查 `problems` 计数）——既避免多实例同时首启插入 admin 与 `FOR UPDATE` 之间的死锁，也保证两道示例题要么整套写入要么整体回滚、不会重复或留下半套数据。管理员首次创建时使用 `OJ_ADMIN_PASSWORD`（默认 `admin123`）作为初始密码；若 `admin` 已存在、配置的密码不是默认值且与当前哈希不匹配，启动时更新管理员密码。

## 7. 页面与接口

页面（Thymeleaf）：

- `/login`、`/register`
- `/` 题目列表（公开题）、`/problems/{id}` 题目详情（题面、样例、代码编辑框、提交按钮、我的提交）
- `/submissions` 我的提交、`/submissions/{id}` 提交详情（判题中自动轮询刷新）
- `/admin/problems` 题目管理、`/admin/problems/{id}` 测试点管理
- `/leaderboard` 排行榜

JSON 接口（供页面 JS 调用）：

- `POST /api/submissions`：`{problemId, language, sourceCode}` → `{id}`；需登录，CSRF 保护；受每用户提交速率（默认 60 次/分，`oj.judge.submission-rate-per-minute`）与未完成任务排队上限（默认 50，`oj.judge.max-queued-per-user`）约束，超限返回 HTTP 429 JSON `{"message": 中文原因}`
- `GET /api/submissions/{id}`：本人或管理员可见，返回状态、结果、各用例状态（隐藏用例只返回状态与耗时，不返回输入/期望输出）

未登录或会话过期访问 `/api/**` 时返回 HTTP 401 与 JSON `{"message":"未登录或会话已过期"}`；页面请求仍重定向到 `/login`，带 `expired` 参数时登录页显示“登录已过期，请重新登录”。提交接口的业务/参数错误返回 4xx JSON `{"message": 中文原因}`，非本人访问他人提交的 API 请求返回 403 JSON `{"message":"无权查看该提交"}`。API 路径的 CSRF 校验失败由 Spring Security `AccessDeniedHandler` 返回 403 JSON `{"message":"页面已过期或 CSRF 校验失败，请刷新后重试"}`，其他 API 权限拒绝返回 403 JSON `{"message":"无权执行该操作"}`（非 API 页面仍走默认 403 页面）。提交详情页的判题轮询在前端检测到 401 后停止并跳转登录。

权限：匿名可看公开题与样例；USER 可提交、看自己的提交；ADMIN 管理题目/测试点、可看所有提交。

防护：`RateLimitFilter` 注册为普通 Spring Bean（容器级 FilterRegistrationBean 显式禁用，避免重复挂载）并加入 Spring Security 链 `CsrfFilter` 之后：POST `/login` 与 POST `/register`（匹配时剥离 contextPath）按客户端 IP 做 60 秒固定窗口限流（默认每分钟 10 / 5 次，可用 `oj.rate-limit.*` 或 `OJ_RATE_LIMIT_ENABLED` 配置或关闭，`oj.rate-limit.window-ms` 可改窗口长度），超限返回 HTTP 429 纯文本；CSRF 失败的请求不消耗限流配额；窗口 Map 每 256 次请求清理一次过期窗口。注意：该限流为单实例内存计数（多实例不共享），反向代理后需开启 `server.forward-headers-strategy` 并禁止绕过代理直连应用端口，否则 `getRemoteAddr()` 会全是代理 IP。提交接口另有上述按用户速率与排队数保护（同为单实例计数）。

## 8. 判题流程

1. 提交写入 `submissions`，`status=PENDING`。
2. Worker 循环（默认 2 个线程）原子领取：`SELECT id FROM submissions WHERE status='PENDING' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`，事务以 `READ_COMMITTED` 隔离级别执行以避免状态索引上的间隙锁死锁，事务内改为 `JUDGING` 并写 `judge_token`、`started_at`。
3. 崩溃恢复：Worker 判题期间定期刷新 `judge_heartbeat_at`；心跳超过 `oj.judge.stale-timeout-ms`（默认 60 秒，按毫秒精度比较，不截断为秒）未更新或 `judge_heartbeat_at IS NULL` 的 `JUDGING` 提交，若 `attempt_count` 未达 `oj.judge.max-attempts`（默认 3）会被重置为 `PENDING` 重试，达到上限则直接置为 `FINISHED` + `SE` 不再重跑。Worker 心跳收到 `false`（token 已失效/任务已被回收）会置位 `tokenInvalid`，立即停止后续测试点并跳过 `complete` 直接清理。应用关闭时调度器先停止领取并等待线程池 5 秒，随后中断 Worker；被中断的 Worker 不写回 `FINISHED`/`SE`，提交保持 `JUDGING` 交由超时恢复重新处理。
4. 准备临时目录 `{oj.judge.work-dir}/{submissionId}-{judge_token}/`，写入 `Main.java` 或 `main.py`；在 POSIX 文件系统上编译阶段目录设为 `0773`、源文件 `0644`，编译结束目录收紧为 `0755`、文件设为 `0644`；非 POSIX 共享挂载不修改权限。随后 bind mount 到容器 `/workspace`。
5. 编译阶段（基础限时 15s，超时后 kill + 强制删除容器清理，最坏墙钟含清理约 31s，不联网）：
   - 编译容器使用 `--user 65534:65534`、`--ulimit nofile=256:256`、`--read-only`、`--tmpfs /tmp:rw,noexec,nosuid,size=64m,mode=1777`、`--cap-drop ALL`、`--security-opt no-new-privileges`，同一判题目录以 `:/workspace:rw` 挂载（仅编译容器可写，用于输出 `Main.class`）。
   - Java：`javac -encoding UTF-8 Main.java`；Python：`python3 -c "compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')"`（只做语法检查，不产生 `__pycache__`）；编译失败或超时 → 整体 CE，保留编译输出（截断），Docker 基础设施错误 → SE。`compile` 外层 `finally` 无条件执行 `docker rm -f` 兜底清理编译容器，防止中断/超时强杀宿主 CLI 后残留 `oj-compile-*`。
6. 逐个执行测试点（按 `order_no` 升序、`id` 升序，`case_no` 取 1..N 位置序号）：
   - Java：`java -Xmx{heapLimit}M -cp /workspace Main`（`heapLimit = max(64, floor(memory_limit_mb × 0.6))`，为 JVM 非堆内存留出余量）；Python：`python3 -B main.py`。
   - 运行容器包含 `--network none`、`--memory {limit}m --memory-swap {limit}m`、`--cpus 1`、`--pids-limit 64`、`--user 65534:65534`、`--ulimit nofile=256:256`、`--read-only`、`--tmpfs /tmp:rw,noexec,nosuid,size=64m,mode=1777`、`--cap-drop ALL`、`--security-opt no-new-privileges`，判题目录以 `:/workspace:ro` **只读**挂载；程序只能写 `/tmp`。容器用后 `docker rm -f`。
   - 超时：watchdog 在 `ceil(time_limit_ms × 语言系数)` 到期后设置 TIMEOUT 并 `docker kill`，之后每 500ms 重试；Worker 对 `docker run` 进程的最长等待时间为该时限加 `oj.judge.run-termination-grace-ms`（默认 5000ms），仍未退出时强制销毁宿主进程并继续后续清理。若 watchdog 已触发 TIMEOUT，但随后 `inspect` 显示容器未 OOM Kill 且干净 `exit 0`（容器内程序已按时自然结束、仅宿主 `docker run` CLI 退出滞后），撤销超时标志按正常完成处理。运行阶段若容器已创建但退出码为 125/127/128 且 stderr 前 1024 字符含 Docker 错误特征，判为基础设施错误（`dockerError=true` → SE）；用户代码自身 `exit 127` 无 Docker 报错时仍判 RE。OLE 与 TIMEOUT 分别用独立标志记录，即使 TIMEOUT 先触发，后续输出超限仍判 OLE（OLE 优先级更高）。
   - 输出上限由监督程序边读边累计，超过 1 MiB 立即异步终止容器并判 OLE；stderr 只保留前 64 KiB 用于错误识别。
   - 遇到第一个非 AC 的用例即停止，后续用例不写入明细（若心跳已确认 token 失效则更早中止且不写回）；全部通过则整体为 AC。
7. 结束时写回提交整体结果、通过用例数、总耗时、最大内存、`finished_at`。

安全边界：Docker 默认共享宿主内核，本沙箱是资源与基本隔离层面的基线，不是对抗强攻击者或多租户公网部署的安全边界；仅用于本地或私有演示。当前容器以非 root 用户运行、工作目录只读、仅 `/tmp` 为受限大小的可写 tmpfs；未实现自定义 seccomp 策略、系统调用过滤或 gVisor/nsjail 等强化方案。

## 9. 并发与一致性

- 领取使用 `FOR UPDATE SKIP LOCKED`，并以 `WHERE status='PENDING'` 条件更新为 `JUDGING`，保证同一提交只被一个 Worker 执行。
- 提交接口不设幂等键；重复点击会产生多条提交，属于预期行为。
- 每次领取生成新的 `judge_token`（UUID），`attempt_count` 加 1。Worker 判题期间每 10 秒刷新 `judge_heartbeat_at`；仅当 `status='JUDGING'` 且（`judge_heartbeat_at IS NULL` 或心跳超过 `stale-timeout-ms` 未更新）时，才进入恢复流程（未超限重置为 `PENDING`，超限置为 `FINISHED`/`SE`）。
- 所有结果回写使用条件更新 `UPDATE submissions SET ... WHERE id=? AND status='JUDGING' AND judge_token=?`，更新 0 行则丢弃本次结果（被接手或重置的旧 Worker 不会覆盖新结果）；`submission_cases` 通过 `UNIQUE(submission_id, case_no)` 在数据库层兜底防并发重复插入，同 token 并发 `complete` 只有一个能成功插入明细。容器名包含 submissionId 与 token，避免新旧尝试冲突。Worker 内部捕获 `InterruptedException` 时先记录局部 `interrupted` 标志、完成清理后再恢复线程中断状态，避免清理用的 `join`/`waitFor` 因中断标志已置位而立即抛异常失效。
- 题目测试点编辑并发：新增/修改/删除/恢复测试点前对题目行执行 `SELECT ... FOR UPDATE`，并依赖 `(problem_id, order_no)` 唯一约束；删除测试点前在持锁事务内检查剩余数量，因此即使并发删除最后两个测试点也至少保留一个；没有测试点的题目不允许恢复为可用。
- 测试覆盖：崩溃后恢复、旧 token 回写失败、多 Worker 并发领取互不重复、测试点顺序号唯一、并发删除最后两个测试点仍保留一个、停机中断不写回失败结果、毫秒级 stale 阈值不截断。

## 10. 判定规则

单用例判定优先级（结合退出码、`OOMKilled` 标记与监督终止信号综合判定）：

1. 基础设施错误（Docker/系统异常，含运行期退出码 125/127/128 且 stderr 前部为 Docker 自身报错，或 Docker inspect 失败）→ SE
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

题目采用软删除（`problems.is_deleted=1`）：列表隐藏，历史提交详情仍可查看，但题目不可见时详情页只显示纯文本标题、不提供跳转链接（管理员仍可访问）。软删除题目可在后台通过“恢复”按钮取消删除（`POST /admin/problems/{id}/restore` 清除 `is_deleted`）；恢复时会锁题目行并检查至少还有 1 个测试点，否则拒绝并提示。测试点采用硬删除，`submission_cases` 只存 `case_no` 与结果，不引用测试点表。测试点新增/修改前校验同一题目的 `order_no` 不重复，并在事务中锁题目行；单个测试点的输入与期望输出均限制不超过 1,000,000 字符；为支持两个 1,000,000 字符字段连同其他表单字段和 `_csrf` 一次提交，Tomcat `max-http-form-post-size` 与 `max-swallow-size` 默认均放宽到 25MB（可用 `OJ_TOMCAT_MAX_POST_SIZE`、`OJ_TOMCAT_MAX_SWALLOW_SIZE` 覆盖）。编辑或删除测试点不会自动重判历史提交，历史结果保留为当时结果；重判功能不在当前范围内。管理员保存题目时至少需要 1 个测试点，删除最后一个测试点的并发请求会被串行化拒绝。

## 13. 参考资料

以下开源项目仅作为架构参考：

- Judge0：<https://github.com/judge0/judge0>
- go-judge：<https://github.com/criyle/go-judge>
- HUSTOJ：<https://github.com/zhblue/hustoj>
- 青岛大学 OnlineJudge：<https://github.com/QingdaoU/OnlineJudge>
