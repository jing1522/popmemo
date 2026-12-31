# PopMemo / 课匣 · 现状（D:\Try）

> 最后核对：2026-12-31（git HEAD 见 `git log -1`）。只写现状；过程看留痕。

## 1. 现在在哪

- 仓库是用户私人的「小工具 / 工具箱」（PopMemo Android + 课匣 CourseBox），不是商业项目；push 由用户执行。
- 设计尺度：唯一使用者是用户本人，优先顺手和维护成本；不为假设风险堆防御代码、确认框或复杂安全体系。仅保留避免数据丢失/重复写入/日期错乱/响铃停不下来的直接必要处理，新增成本先讲实际用途。
- PopMemo：1.2.0 已真机验证、提交 `f2dfb27`、tag `popmemo-v1.2.0`；1.3.0 代码已提交（`11db9f4` 暂存管理、`55c5ffe` 浮窗拍照、`cde3fef` AI 对话记忆与数据读写、`6555be8` 文档/版本号），待真机验证、未打 tag。
- 课匣：0.6 稳定版；工作区有未提交的课匣改动（非本轮），别动、别 `git add -A`。
- PopMemo 1.4.0（versionCode 8）：本地响铃、重复记录合并、持续记忆、长期作业启动提醒；已离线编译，用户2026-12-31确认真机验证通过，并授权提交推送。1.3.0 不补打 tag。

## 2. 事实表

| 项 | 现状 | 依据 |
|---|---|---|
| PopMemo 版本 | 1.4.0（versionCode 8），用户确认真机通过 | `build.gradle`、用户反馈 |
| PopMemo 构建 | `:assembleDebug --offline -x keepApk` 通过（2026-12-31），仅 POP 模块 | 本机输出 |
| PopMemo APK | `build/outputs/apk/debug/popmemo-debug.apk`，1.4.0 已获用户真机通过反馈 | APK 元数据、用户反馈 |
| PopMemo 发布 | `popmemo-v1.4.0` 已推送，GitHub Release 含 `popmemo-1.4.0.apk`（319434字节）；1.0.0旧安装包保留 | GitHub API回读及SHA-256一致 |
| 1.2.0 功能 | 默认提醒（日期任务 08:00 + 前晚 23:00 提前一次）、deepseek-flash、AI 记忆库、截图记待办、任务详情 note、浮窗暂存（私密/灵感 + AI 标题 + 导出）、浮窗分段按钮（今天/以后/暂存）与底部折叠 `<`/`>`、App 内选图、AI 写系统时钟（SET_ALARM） | 代码 / CHANGELOG |
| 1.3.0 暂存管理 | 设置「暂存管理…」或浮窗暂存页「管理」进入；按灵感/私密分组，勾选导出所选 MD/JSON，可两栏互移 | `StashManageActivity` |
| 1.3.0 浮窗拍照 | 浮窗底部操作行「拍照」→ 系统相机（`ShareActivity.ACTION_CAMERA` + `PhotoProvider` 临时缓存），拍完走识别/勾选确认；主界面「选图」仍走相册 | `FloatingBall.openCamera()`、`ShareActivity.takePhoto()` |
| AI 对话记忆 | prefs `ai_chat` 存最近 3 轮问答；执行后记录实际反馈；「新对话」清空聊天，不清长期记忆 | `AiChatStore`、`FloatingBall` |
| AI 读写数据 | `ops`：edit / done / delete / stash_add / stash_delete；上下文待办和灵感带 `[id]`；一轮改动可整库快照撤销；私密暂存永不进上下文，stash_delete 只认灵感 | `AiAssistant.parseOp/applyOps`、`FloatingBall.undoCreated` |
| 数据位置 | prefs `popmemo`：`memos`、`stash`、`ai_chat`、`ai_memory`、`deepseek_key`、`stash_kind` 等；filesDir：`bg.jpg`、`character.jpg` | 代码 |
| 依赖 | 零第三方依赖；Java + 原生 View；minSdk 26，targetSdk 35 | `build.gradle` |
| 课匣版本 | 0.6（versionCode 6） | `coursebox/build.gradle` |
| 课匣未提交 | `coursebox/AndroidManifest.xml`、`Box`、`CourseActivity`、`MainActivity`、`Thumb` 已改；新增 `PreviewActivity`、`PromptDump`；另有原型/素材目录与需求说明 md | `git status` |
| 课匣功能 | 课程→格子收纳、分享入库、批量整理、SAF 浏览、SHA-256 去重、搜索、7 天回收站、按课程导出、整库备份、崩溃日志、读正文归类（docx/pptx/txt/md） | 代码 / CHANGELOG |
| 测试 | tool/ 下离线 JVM 核验：记忆15案例436断言、长期启动55检查、去重/日期12检查、响铃调度16场景60断言；不等于真机/API测试 | `_tmp/pop-memory-runtime`、`_tmp/start-reminder-jvm`、`_tmp/reminder-scheduler-jvm` |
| 外部动作 | push 由用户执行；tag 只打在有真机验证的版本上 | 用户规则 |

## 3. 待验证

- 用户已反馈1.4.0真机验证通过；后续问题：12/24小时口语时间歧义，拟结合上下文/明确偏好并展示解释结果，尚未改代码，避免改变本次验收版本。
- 1.4.0：浮窗撤销条有「＋记一条」；输入即提交前次删除。响铃通知停止/稍后10分钟、修改/删除取消、重复任务完成需真机核验。AI「明天下午三点提醒交作业」需真实API确认 items 日期/时间/ring；未使用用户 key 调用服务。
- 持续记忆：prefs `ai_learned_memory` 版本1，最多40条；单轮最多5个有原文依据的更新，输入最多6条/1400字符。记忆库可查看/删除，聊天只留3轮；新对话不清长期记忆。过期/覆盖已本地测试，真实模型提炼效果待验证。
- 长期作业：创建时距截止至少7天的学习任务满24小时可进入12:30解锁卡，每条至少72小时一次；主界面点任务和浮窗「开始做」显式改状态，AI也能标开始；开始/展示状态在 `start_reminder` prefs，备份v2含它，兼容v1。
- 1.3.0：暂存管理页勾选/导出/互移；浮窗「拍照」能打开系统相机、拍完识别、用完删缓存；AI 续聊与「新对话」；AI edit/done/delete/stash 操作和撤销；私密不进 AI 上下文。
- 1.2.0 遗留：真 key 的 AI 问答/代记/摘要/灵感起标题/看图；12:30 红卡、08:00 摘要、周日回顾准点触发；从相册/聊天分享 `content://` 图片；AI 写系统时钟（MIUI）；浮窗展开后键盘顶出/顶出屏幕；旧暂存归私密后需在 1.3.0 管理页手动移入灵感才会给 AI 读。
- 待拍板：混池条目默认日期；提醒「稍后 10 分钟」与常驻「静默 1 小时」是否统一；是否做习惯学习。
- 未做：主列表「今天/以后」仍非 tab（条目多时空白横滑翻页失效）；主界面/悬浮球/弹窗三入口主次未体现。
- 1.3.0 tag 未打。

## 4. 文件地图

- PopMemo 根模块 `src/main/java/com/popmemo/`：
  - 1.4新增：`AlarmRingService` 本地响铃；`MemoDedup` 去重；`AiMemoryStore` 结构记忆；`StartReminder` 长期学习任务的启动/展示状态。
  - `FloatingBall` 悬浮球面板（三模式、折叠、拍照、AI 回答/撤销）；`MainActivity` 主界面；`SettingsActivity` 设置；`MemoryActivity` AI 记忆库；`ShareActivity` 截图/选图/拍照页；`PhotoProvider`（1.3.0）拍照临时文件 ContentProvider；`ScreenshotAi` 看图提取；`StashManageActivity`（1.3.0）暂存管理；`StashStore`/`StashExport` 暂存与导出；`AiAssistant` AI 请求/解析/操作；`AiChatStore`（1.3.0）对话记忆；`AiMemory` 用户档案；`Memo`/`MemoStore` 待办；`ReminderScheduler`/`ReminderReceiver`/`Notifications` 提醒；`UnlockService`/`UnlockAccessibilityService`/`UnlockOverlay` 解锁弹窗；`Timetable`/`TimetableActivity`/`WeekActivity`/`Course*` 课表；`BackupHelper` 备份；`LocalParser` 自然语言日期；`Ui` 视觉常量。
  - `src/main/res/layout/activity_main.xml`；其余界面代码拼装。
  - 文档：`CHANGELOG.md`、`README.md`、`PROJECT.md`、`POPMEMO-迭代记录.md`、`AGENTS.md`。
- 课匣 `coursebox/src/main/java/com/coursebox/`：`MainActivity`、`CourseActivity`、`ImportActivity`、`BrowseActivity`、`CaptureActivity`、`TrashActivity`、`HelpActivity`、`Pick`、`Box`、`Store`、`Models`、`Classifier`、`DocText`、`CourseExport`、`Backup`、`CrashLog`、`Thumb`、`Ui`、`FileServer`、`PreviewActivity`（未提交）、`PromptDump`（未提交）。
- 留痕区：与仓库同级的 `..\AI留痕\Try\`（只增不改，不写绝对路径/密钥）。

## 5. 已否决方案

- 解锁弹窗底部加「长期计划」小框 —— 用户否决，要悬浮球翻页。
- 靠点顶部小圆点翻页 / 上下滑换页 —— 用户嫌麻烦、难受；改成分段按钮。
- 功能藏在长按里 —— 入口必须可见。
- 为稳妥加二次确认弹窗 —— 不要多余确认和兼容层。
- 悬浮球做大、信息堆多 —— 用户要占地小。
- 删掉解锁弹窗 —— 保留，可总开关关闭。
- 1.2.0 按功能点拆 hunk 提交 —— 改动交错风险大，用户同意合成单提交。
- 1.3.0 AI 记忆与数据 ops 拆分提交 —— 解析段相邻，合成一个提交。

## 6. 怎么跑

- 工作目录：`D:\Try`（Windows 权限异常时需全权限；写入用绝对路径）。
- 编译 PopMemo：`& "d:\qingting\tools\gradle-8.11.1\bin\gradle.bat" assembleDebug --console=plain -q -x keepApk`；产物 `build/outputs/apk/debug/popmemo-debug.apk`。
- 仅编译POP用 `:assembleDebug`。JDK17若报 UnixDomainSockets `Invalid argument: connect`，本次进程设 `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=D:\Try\_tmp\unavailable-socket-dir`（此目录保持不存在），让JDK回退TCP；无需改系统设置/项目依赖，离线构建可用。
- 编译课匣：`& "d:\qingting\tools\gradle-8.11.1\bin\gradle.bat" :coursebox:assembleDebug --console=plain -q`；产物 `coursebox/build/outputs/apk/debug/*.apk`。
- 工具链：JDK 17、Gradle 8.11.1、AGP 8.7.3；adb 在 `D:\qingting\tools\platform-tools\adb.exe`；AVD `popmemo` 启动不稳，仅当备选。
- 提交：只 `git add` 指定文件，绝不 `git add -A`；一个提交一个功能点；信息 `feat:/fix:/docs:/style:/chore: <中文一句话>`；push 归用户；禁止 `--force`/改写历史。
- 流程：改 → 编译通过 → 交 APK 路径给用户真机验证 → 通过后按功能提交/打 tag（`popmemo-vX.Y.Z` / `coursebox-vX.Y`）→ 写留痕 + 覆盖刷新本文件。
- 开工必读：本文件（≤120 行）→ 留痕最后 3 条；引用第 1 节关键行与最后一条留痕的「没做什么/下一步」再动手。
