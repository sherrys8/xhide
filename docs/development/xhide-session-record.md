# xhide 会话全记录：从 P2–P8 移植到 V7 界面落地

> 记录范围：本会话全部需求、实现、排查过程、踩坑与结论。
> 仓库：`sherrys8/xhide`，分支 `main`。
> 记录时间：2026-11-08。
> 当前 HEAD：`7c27bd8 feat: V7 整版布局落地（62% 底部抽屉 + 五 Tab + 状态组）`，CI 已全绿。

---

## 目录

1. [项目背景与目标](#1-项目背景与目标)
2. [需求演进时间线](#2-需求演进时间线)
3. [系统架构与关键机制](#3-系统架构与关键机制)
4. [功能实现：P2–P8 全量移植](#4-功能实现p2p8-全量移植)
5. [设置页入口与 WCS 抢槽问题](#5-设置页入口与-wcs-抢槽问题)
6. [真机问题排查实录](#6-真机问题排查实录)
7. [诊断区：预期缺失 vs 真错误](#7-诊断区预期缺失-vs-真错误)
8. [CI 流水线与编译失败链](#8-ci-流水线与编译失败链)
9. [UI 设计稿 V1–V7 演进](#9-ui-设计稿-v1v7-演进)
10. [V7 落地实现（Compose）](#10-v7-落地实现compose)
11. [代码模式与硬性约束](#11-代码模式与硬性约束)
12. [环境、工具与常用命令](#12-环境工具与常用命令)
13. [当前状态与下一步](#13-当前状态与下一步)

---

## 1. 项目背景与目标

### 1.1 项目定位

xhide 是一个 LSPosed 模块，在微信进程内按"界面"隐藏指定联系人。它不是简单的"删除聊天记录"或"改名"，而是在 20 多个界面/数据通路上统一过滤，让被隐藏的联系人"在该出现的地方都不出现"。

模块自身有一个独立 App（模块进程），但所有真实数据（名单、开关、日志）都在微信的私有目录下，因此：

- **App 端只能做入口和信息展示**，不能宣称"注入成功"这类需要读微信数据才能得出的结论。
- **设置页必须画在微信进程内**（通过 LSPosed 入口注入），才能读写 MMKV 与微信数据库。

### 1.2 两条参考基线

| 基线 | 说明 |
| --- | --- |
| `d75ee97c`（WCS） | 同作者的另一个模块（微信密友/WcS），本项目的功能蓝本 |
| `hide-contacts-reference.md` | 隐藏面清单与语义说明，决定开关粒度 |

移植原则：**行为对齐 WCS，代码风格与工程约束对齐 xhide 自身的 AGENTS.md**。

### 1.3 原始任务来源

会话开始时分析了一份 62,255 行的开发会话记录（`规划微信密友模块_2026-11-07.md`），从中提炼出 P0–P8 阶段划分、WCS 参考实现、CI/Telegram 闭环，以及当时的卡点（设置页入口与 WCS 重叠）。

---

## 2. 需求演进时间线

按用户实际提出的顺序整理，每一项都对应代码或设计稿的落地。

| # | 需求 | 结果 |
| --- | --- | --- |
| 1 | 根据会话文档分析 xhide 项目 | 输出阶段划分、卡点、参考实现对照 |
| 2 | P1 真机验证发现设置页入口与 WCS 重叠，确认是抢槽；抓日志、修复、不提交，然后做 P2–P8 | 定位抢槽根因，完成 P2–P8 全量移植 |
| 3 | "刚才你下载的东西在哪？所有工具都在 D 盘" | platform-tools 迁到 `D:\android-sdk-lite\platform-tools\` |
| 4 | 自查全部代码，没问题就提交推送、开始 CI | 多轮 CI 失败逐项修复，`55fade8` 首次全绿 |
| 5 | "为什么每次都要选择 git" | 说明权限弹窗需选"始终允许"或加白名单 |
| 6 | 真机反馈"一个功能都没用，设置页也没有 xhide" | 日志+MMKV 证明功能其实生效；修复设置页不注入 |
| 7 | "为什么显示的是 WcS 设置？长按、三击恢复无效" | 修 resId 撞号；修手势挂载 |
| 8 | 再加"设置页开关" | 新增 `hide_settings_page_entry` |
| 9 | 设置弹窗最下面有报错 | 诊断区分"预期缺失"与"真错误" |
| 10 | 美化 App 与设置弹窗；弹窗"一半屏幕多一点点"；给可点击 HTML；不提交 | V1 设计稿 |
| 11 | 再设计一版 | V2（深色玻璃拟态） |
| 12 | 基于 V2 出 V3：亮/暗对比 + 液态玻璃 + 开关 | V3 |
| 13 | 不要彩色；App 端不显示名单/隐藏面/触发方式；说明直给；修文案不实时刷新；出 V4 | V4 + `TextEditRow` 刷新修复 |
| 14 | "更丑了，不要这个配色" | 弃 V4，改 V5（石墨靛蓝） |
| 15 | "还是不好看，加莫奈取色和开关" | V6 |
| 16 | 液态玻璃开关在哪 | 说明只在设计稿；提出落地选项 |
| 17 | "都添加，然后放到状态组里面，不要放在 APP 里面，设计完给我看 V7" | V7 设计稿 |
| 18 | "提交推送看看效果" | 落地两个开关（`8ed6814`） |
| 19 | "V7 设计稿没有改吗？？怎么还是原来的布局" | 承认只落地了一半，给出 A/B 选项 |
| 20 | `A` | 落地 V7 整版布局 → `7c27bd8`，CI 全绿 |
| 21 | 把本次对话写成 MD | 本文档 |

---

## 3. 系统架构与关键机制

### 3.1 模块入口与进程模型

```
LSPosed
  └─ libxposed standard 入口（META-INF/xposed/*）
       └─ core/Boot.kt          ← 每个进程各跑一次
            ├─ core/ProcessType.kt   判定 main / push / 模块自身
            ├─ core/Registry.kt      按进程装配 Feature / Service
            └─ core/Prefs.kt         微信私有目录下的 MMKV
```

- 微信有多个进程（主进程、`:push`、小程序等）。**不是所有进程都需要全部 Feature**，`Registry` 按 `ProcessType` 装配。
- 通知类 Feature 必须同时挂在 main 与 push（`HideContactsNotifications` 就是独立 main+push Feature）。

### 3.2 三态模型（最容易踩坑的地方）

| 状态 | 存储位置 | 语义 |
| --- | --- | --- |
| `hidden_contacts` | MMKV 落盘 | 用户配置的隐藏名单（wxid 集合） |
| `hide_away_hidden` | MMKV 落盘 | "离开微信/息屏后进入隐藏态"的持久标记 |
| `temporarilyShown` | **仅内存** | 本次会话临时显示（长按/三击/#show 触发） |

关键点：**`temporarilyShown` 不落盘**。重启微信后回到"按 `hide_away_hidden` 决定"的状态。

另一个真实踩坑：用户反馈"一个功能都没用"，实际上是重新打开总开关时把 `awayHidden` 复位成了 idle，导致看起来"什么都没隐藏"。日志与 MMKV 当时都证明：名单 2 人、开关全开、通讯录计数 `-2`、FTS 过滤生效——功能是好的，是状态语义被误读。

### 3.3 偏好读写

```kotlin
object Prefs {
    const val NAME = "xhide_prefs"
    private val store: MMKV by lazy { MMKV.mmkvWithID(NAME, MMKV.MULTI_PROCESS_MODE) }
    fun getBool(key: String, default: Boolean = false): Boolean
    fun putBool(key: String, value: Boolean)
    fun prefOption(key: String, default: Boolean): ReadWriteProperty<Any?, Boolean>
    // Int / Long / String / Set<String> 同名重载
}
```

- `MULTI_PROCESS_MODE` 是必须的：主进程写、push 进程读。
- `prefOption` 适合做属性委托，但**在 Compose 里直接读委托不会触发重组**（委托没有 snapshot key）——这是后面 `TextEditRow` 不刷新的根因。

### 3.4 方法解析：DexKit + reflekt 双通道

```kotlin
// 1) DexKit 侧：按字符串签名匹配方法
private val methodX by dexMethod(allowFailure = true) {
    matcher { usingEqStrings("some", "strings") }
}

// 2) reflekt 侧：拿到类后按条件找成员再挂 hook
Class::class.reflekt()
    .firstMethod { /* 条件 */ }
    .self                       // ← 少了这个，拿到的是 KMember，不能挂 hook
    .hookBefore { param ->
        // 读 Prefs、改写参数
    }
```

两种失败必须区分：

- `allowFailure = true` 且未匹配 → **预期缺失**（该机型/该版本没有这个方法），功能降级但不报错。
- 匹配到了但 hook 抛异常 → **真错误**，必须标红。

### 3.5 SQL 双通路

微信的数据库访问有两层：

1. `SQLiteDatabase.rawQuery(sql, args)` —— 大部分列表/搜索走这里。
2. `rawQueryWithFactory(...)` —— 部分新版页面绕过第 1 层。

两条都要 hook，否则会出现"会话列表隐藏了但搜索还能搜到"这类漏面。

`feature/SqlRules.kt` 里的 10 条规则负责：给 SQL 追加 `AND username NOT IN (...)`、处理 `INSERT ... ON CONFLICT`、FTS 虚拟表过滤等。

朋友圈更麻烦：feed 与 comment 是两套 SQL，需要分别改写（`HideContactsMoments.kt`）。

---

## 4. 功能实现：P2–P8 全量移植

### 4.1 文件清单与职责

| 文件 | 阶段 | 职责 |
| --- | --- | --- |
| `feature/SqlRules.kt` | P2 | SQL 改写规则集（10 条） |
| `host/Database.kt` | P2 | 双通路挂载：`rawQuery` + `rawQueryWithFactory` |
| `feature/HideContactsLists.kt` | P3 | 会话列表、通讯录、群成员、标签等列表层过滤 |
| `feature/HideContactsSearch.kt` | P3 | 全局搜索与 FTS 过滤 |
| `feature/HideContactsMoments.kt` | P4 | 朋友圈 feed/comment 改写、互动红点 |
| `feature/HideContactsHomeDot.kt` | P4 | 会话列表标题栏红点 |
| `feature/HideContactsExtraSurfaces.kt` | P4 | 收藏、微信运动、最近转发、存储空间、状态 |
| `feature/HideContactsVoip.kt` | P5 | 音视频通话不响不显示 + 自动拒绝 |
| `feature/HideContactsNotifications.kt` | P5 | 消息通知（main + push 双挂） |
| `feature/HideContactsProfile.kt` | P6 | 资料页：禁入聊天、禁看资料、模拟非好友、拦截加好友、隐藏朋友圈入口 |
| `feature/HideContactsBlock.kt` | P6 | 访问控制的公共判定 |
| `feature/HideContactsSchedule.kt` | P7 | 定时显示/隐藏（每天定点 / 一次性） |
| `feature/HideSurfaces.kt` | P8 | 开关枚举与分组（六组 25 面） |
| `feature/HideContactsSettings.kt` | P8 | 设置弹窗（V7 抽屉） |

### 4.2 隐藏面分组（`SurfaceGroup`）

| 分组 | 面（示例） |
| --- | --- |
| 会话与消息 | 会话列表、未读角标、自动免打扰、消息通知、标题栏红点、微信团队提醒、拍一拍 |
| 通讯录与搜索 | 通讯录、通讯录标签、新的朋友、群成员列表、全局搜索 |
| 朋友圈与视频号 | 朋友圈消息、朋友圈互动、分组图标、发现页红点、视频号点赞 |
| 其他入口 | 收藏、微信运动、最近转发、存储空间管理、状态 |
| 通话 | 音视频通话（+ 自动拒绝） |
| 访问控制 | 禁止进入聊天、禁止查看资料、资料模拟非好友、拦截提交加好友、隐藏资料页朋友圈入口 |

**所有面默认关闭**：打开总开关并选人，不应该静默隐藏任何东西。

### 4.3 破坏性代价必须写在开关旁边

这是评审时反复强调的原则，已固化为字符串资源：

- **未读角标**：靠把会话标成已读实现，被清掉的未读事后无法还原。
- **自动免打扰**：加入名单时立刻开免打扰；取消名单不还原原状态。
- **拍一拍**：来自隐藏联系人的拍一拍会被直接丢弃，那一行根本不落库。
- **通讯录标签**：在存储层筛，代价是按标签群发时隐藏联系人也收不到。
- **音视频通话**：只开这一面是本机不响不显示，对方仍响到 60 秒超时；要拒接需同时开「自动拒绝」。

### 4.4 编译期需要补的 stub

为了在非微信 APK 环境下编译，需要为宿主类提供最小 stub（`app/src/main/java/com/tencent/...`）：

- `com/tencent/wcdb/compat/SQLiteDatabase.java`
- `SnsObject.java` / `SnsCommentFooter.java`
- `VoipForegroundService.java`（**必须是 concrete 类，补 `onBind`**）
- `ContactInfoUI.java`

stub 只提供签名，不实现逻辑；运行时全部被宿主真实类覆盖。

---

## 5. 设置页入口与 WCS 抢槽问题

### 5.1 现象

P1 真机验证：xhide 的设置入口与 WCS 的入口**重叠**，只能看到一个（或互相覆盖）。

### 5.2 根因

微信设置页的 `SettingGroupPersonalInfo.location` 是一个链式结构：

```
search → WcS 行 → PersonalInfo
```

WCS 与 xhide 都用了 `hookBefore` **直接覆写** `location`，后挂的赢——这就是"抢槽"。谁后 hook 谁把对方的节点顶掉。

### 5.3 三次迭代

| 方案 | 做法 | 结果 |
| --- | --- | --- |
| ① 纯 `frontItem = SettingGroupPersonalInfo` | 不覆写 location，只改 frontItem | 真机 **xhide 行不渲染**（宿主不认这个 frontItem） |
| ② `hookBefore` 覆写 | 沿用 WCS 写法 | 继续抢槽 |
| ③ `hookAfter` 拼接（最终） | 读 WCS/宿主写好的**最终** `location` → 把 xhide 行锚到它后面 → 再让 `PersonalInfo` 指向 xhide | 成功，形成 `search → WcS → xhide → PersonalInfo` |

核心代码形态（`host/SettingsPage.kt`）：

```kotlin
// hookAfter：等 WCS 与宿主都写完，再在链尾插入自己
methodLocation.hookAfter {
    val current = /* 读取最终的 location */
    // xhide 行 → 指向 current；PersonalInfo → 指向 xhide 行
}
```

### 5.4 resId 撞号

WCS 与 xhide 的动态设置行都用**负数 resId**，且都从 `-2000` 开始。撞号的结果是：xhide 行显示成了 **"WcS 设置喵"**（`getString` hook 按 resId 查表，取到了 WCS 的文案）。

修复：xhide 的 resId 基址改到 `-20000`，与 WCS 完全隔离。

### 5.5 设置页开关

新增 `hide_settings_page_entry`（默认 true）：

- 打开 → 在微信设置页注入 xhide 行，并改 `PersonalInfo.location`。
- 关闭 → 不注入行、不改 location，设置页恢复原样。

实现上**每次注入都重新读 MMKV**，而不是缓存到静态变量——这样切换开关后重新进设置页立即生效。

---

## 6. 真机问题排查实录

### 6.1 排查方法论（本次形成固定套路）

1. **看模块日志**：`/storage/emulated/0/Android/data/com.tencent.mm/xhide/logs/xhide-YYYY-MM-DD.log`
2. **看 logcat**：确认 hook 是否挂上、有无 `ClassNotFound` / `NoSuchMethod`
3. **看 MMKV 落盘值**：判断"用户以为没生效"还是"真的没写进去"
4. **看视图层级**：`findViewById` 判据、`uiautomator dump`、必要时打印 View 树
5. **看截图**：视觉问题必须截图确认，不能靠推断
6. **改完必过 CI**：本机无 `compileSdk 37`，CI 是唯一编译判据

### 6.2 手势（长按 / 三击）挂不上

| 现象 | 原因 | 修复 |
| --- | --- | --- |
| 首帧无效 | 首帧 `findViewById(android.R.id.text1)` 为空 | 400ms × 8 次重试 |
| 仍无效 | 页面有**多个** `android.R.id.text1`，手势被挂到了搜索行 | 改用 Toolbar 结构判据（与 `HideContactsHomeDot` 同一套） |
| 难以确认 | 无日志 | 加 `title gestures attached` 日志 |

结构判据的核心：不是"找第一个 text1"，而是"找标题所在的 Toolbar，再挂到它的标题 View 上"。

### 6.3 "一个功能都没用"

结论：**功能是生效的**。

证据链：

- 日志：各 Feature 的 hook 都命中。
- MMKV：名单 2 人、各开关为 true。
- 通讯录计数：`-2`。
- FTS：搜索已过滤。

真实问题是**隐藏态语义**：重新打开总开关把 `awayHidden` 复位成 idle，用户看到"都回来了"就以为功能失效。修复方向是让 `setEnabled(true)` 不要无条件清空 `awayHidden`。

### 6.4 设置弹窗底部"报错"

用户截图指出弹窗最下面有红色报错。实际内容是：

```
methodVoipLegacyInsertMsg: EXPECTED_FAILURE no method matched
```

这是 legacy VoIP 通话记录的兜底方法在本机不存在，属于**按设计降级**，不是错误。修复见第 7 节。

---

## 7. 诊断区：预期缺失 vs 真错误

### 7.1 问题

`allowFailure = true` 的解析项在日志里记 `EXPECTED_FAILURE`，UI 把所有失败都当错误标红，用户以为模块坏了。

### 7.2 方案

把诊断结果分成两类，分别用不同颜色和文案：

| 类别 | 来源 | UI 表现 |
| --- | --- | --- |
| 真错误（`diagnostics()`） | 解析到但 hook 失败、启动异常等 | 红色，标题「未解析项」 |
| 允许缺失（`expectedDiagnostics()`） | `allowFailure` 落空 | 灰色，标题「允许缺失项（对应面按设计降级，不影响其它功能）」 |

涉及文件：

- `core/DexResolve.kt`：区分记录两类失败。
- `core/Boot.kt`：`diagnostics()` / `expectedDiagnostics()` 两个出口。
- `ui/Diagnostics.kt`：分组渲染 + 颜色。

### 7.3 设计取舍

诊断不是"错误弹窗"，而是"状态报告"。微信升级后最诚实的症状是"几个面悄悄失效"，用户需要能区分"版本不匹配"和"功能坏了"。

---

## 8. CI 流水线与编译失败链

### 8.1 流水线

`.github/workflows/build.yml`，两个 job：

1. `build`：Gradle 编译 + 产出 APK artifact。
2. `upload-telegram`：把 APK 投递到 Telegram「备份」群。

### 8.2 无 gh CLI 的替代方案

本机没有 `gh`，改用 GitHub REST API + 凭据：

```bash
TOKEN=$(printf 'protocol=https\nhost=github.com\nusername=sherrys8\n\n' \
  | git credential fill 2>/dev/null | sed -n 's/^password=//p')

curl -s -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/sherrys8/xhide/actions/runs?per_page=5"
```

产物下载：

```bash
curl -sL -H "Authorization: Bearer $TOKEN" \
  "https://api.github.com/repos/sherrys8/xhide/actions/artifacts/<id>/zip" -o apk.zip
```

### 8.3 提交与失败原因对照

| 提交 | 内容 | 结果 |
| --- | --- | --- |
| `c792c9d` | P2–P8 全量移植 + 抢槽修复 | 失败：`VoipForegroundService` 缺 `onBind` |
| `201f3b1` | stub 补 `onBind`（concrete Service 子类必须实现抽象方法） | 失败：reflekt 调钩子缺 `.self` |
| `ae248ab` | 三处查询监听钩子补 `.self` | 失败：缺 import、顶层函数未限定接收者、缺 `autoRejectVoipEnabled` |
| `55fade8` | 补 `hookBefore`/`reflekt` import；Profile 顶层函数加 `HideContacts` 接收者；补别名 | **首次全绿** |
| `854d84a` | 设置页行改拼接（after 钩读最终 location） | 绿 |
| `6736f40` | 修 resId 撞号 + 手势首帧失败 | 绿 |
| `a3205eb` | 手势改 Toolbar 结构判据 + 设置页开关 | 失败：缺 `ViewGroup` import |
| `bd3bdb1` | 补 `ViewGroup` import | 绿 |
| `6e128ac` | 诊断区分预期缺失与真错误 | 绿 |
| `2e59d94` | V7 两个外观开关落地 | 失败：Compose 委托 setter 与手写 setter 签名冲突 |
| `8ed6814` | 改名 `setGlassEnabled` / `setMonetEnabled` | 绿 |
| `7c27bd8` | **V7 整版布局落地** | **绿（build + upload-telegram 均 success）** |

### 8.4 三个高频编译坑

1. **`reflekt` 链少 `.self`**：`firstMethod {}` 返回 `KFunction`/`KMember`，直接 `.hookBefore` 会挂不上或编译不过。
2. **Service stub 必须 concrete**：`VoipForegroundService` 继承 `Service`，必须实现 `onBind`，否则抽象类不能被宿主实例化。
3. **Compose 委托属性 vs 手写 setter**：`var liquidGlass by mutableStateOf(...)` 会生成 `setLiquidGlass`，再手写同名 `fun setLiquidGlass(...)` 就是 JVM 签名冲突。

### 8.5 环境限制

本机只有 `android-34`，项目 `compileSdk 37`，**本地无法编译**。因此：

- 本地只做静态自检（import、资源引用、括号平衡、XML 合法性）。
- 编译正确性以 CI 为唯一判据。

---

## 9. UI 设计稿 V1–V7 演进

设计稿全部是**可点击的单文件 HTML**，存放在 `.workbuddy/designs/`（该目录被 `.gitignore` 忽略，不提交）。

| 版本 | 文件 | 方向 | 用户反馈 |
| --- | --- | --- | --- |
| V1 | `ui-design-v1-紫粉渐变白卡.html` | 紫粉渐变 + 白卡 | 迭代起点 |
| V2 | `ui-design-v2-深色玻璃拟态.html` | 深色玻璃拟态 | "V2 不错" |
| V3 | `ui-design-v3-亮暗对比-液态玻璃.html` | 亮/暗对比 + 液态玻璃 + 开关 | 继续 |
| V4 | `ui-design-v4-单色玻璃.html` | 去彩色 | "更丑了，不要这个配色" |
| V5 | `ui-design-v5-石墨靛蓝.html` | 石墨靛蓝 | "还是不好看" |
| V6 | `ui-design-v6-莫奈取色.html` | 加莫奈取色 + 开关 | 开关位置不对 |
| V7 | `ui-design-v7-状态组外观开关.html` | 两个开关移进「状态」页「外观」组 | 采纳，落地 |

### 9.1 V7 的版式规格

- **抽屉高度 62%**（"一半屏幕多一点点"），贴底、全宽、顶部 26px 圆角、上方遮罩 `rgba(0,0,0,.5)`。
- **结构**：grabber → 标题「密友设置」+ 关闭 → 分段 Tab（状态/时机/隐藏面/定时/诊断）→ 可滚动内容区。
- **状态页**：启用密友、设置页开关、配置隐藏列表、设置指令 → 分隔标签「外观 · 仅本弹窗可设，App 端不显示」→ 液态玻璃 `ON`、莫奈取色 `跟随壁纸`。
- **隐藏面页**：六个可折叠组卡片，右侧圆点汇总该组已开数量。
- **App 端**：英雄卡（xhide + 一句话说明）→ 单个 CTA → 「打开方式」卡 → 「日志」卡。**不放任何外观开关、名单、隐藏面。**

### 9.2 设计稿里修的两个 bug

1. **玻璃开关点了没效果**：class 挂在 `<html>`，CSS 却写 `body.glass`，永远不匹配。改为 `html.glass`，并补 `html.noglass` 的实心平面回退规则。
2. **两行开关被底部裁切**：抽屉 59% → 62%，状态卡行距压缩。

### 9.3 设计稿验证方式

用无头 Chrome 渲染截图 + 视觉核对：

```bash
"/c/Program Files/Google/Chrome Beta/Application/chrome.exe" \
  --headless=new --no-sandbox --disable-gpu --hide-scrollbars \
  --window-size=1480,1700 --screenshot="out.png" "file:///D:/.../ui-design-v7.html"
```

另外用 Python 做结构校验（未闭合标签、`getElementById` 引用的 id 是否存在）和 `node --check` 做脚本语法校验。

---

## 10. V7 落地实现（Compose）

### 10.1 弹窗容器：从居中对话框改底部抽屉

`ui/HostDialog.kt`：

```kotlin
fun showComposeDialog(
    context: Context,
    directlyDismissable: Boolean = true,
    dismissOnTouchOutside: Boolean = directlyDismissable,
    bottomSheet: Boolean = false,        // 新增
    content: @Composable () -> Unit,
): ComponentDialog
```

关键点：

- 窗口尺寸必须在 **`show()` 之后**设置，浮层 dialog 在 attach 时会重置 layout params：

```kotlin
show()
if (bottomSheet) {
    window?.apply {
        setGravity(Gravity.BOTTOM)
        setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            (context.resources.displayMetrics.heightPixels * 0.62f).toInt(),
        )
        setDimAmount(0.5f)
        setWindowAnimations(0)   // 默认是从中心缩放，抽屉不能用这个
    }
}
```

- 圆角只有上方：`RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)`。
- 玻璃态：`Surface` 半透明 + 1dp 高光描边 + `setBackgroundBlurRadius` 反射（API 31+，失败则只留半透明与描边）。
- 关闭回调：

```kotlin
fun showComposeSheet(
    context: Context,
    content: @Composable (dismiss: () -> Unit) -> Unit,
): ComponentDialog {
    var dialog: ComponentDialog? = null
    dialog = showComposeDialog(context, bottomSheet = true) {
        content { dialog?.dismiss() }
    }
    return dialog
}
```

`dialog` 在组合期可能尚未赋值，但 `dismiss` 只会在用户点击时执行，所以捕获 `var` 是安全的。

### 10.2 新增 `ui/Sheet.kt`

| 组件 | 作用 |
| --- | --- |
| `SheetScaffold(title, tabs, onClose, content)` | grabber + 标题/关闭 + 分段 Tab + 内容区 |
| `SheetPane(content)` | 每个 Tab 独立的 `verticalScroll`，切 Tab 回到顶部 |
| `SheetCard(content)` | 18dp 圆角卡片，玻璃态时半透明 + 描边 |
| `CardLabel(text, sub)` | 「外观」子组标签 + 底部细分隔线 |
| `GroupCard(title, dots, initiallyOpen)` | 可折叠组卡片，右侧圆点汇总已开数量 |

Tab 不使用 Material3 `TabRow`，而是自绘分段控件（圆角容器 + 选中 pill 填充 primary），以对齐设计稿。

### 10.3 设置页：五个 Tab

`feature/HideContactsSettings.kt`：

```kotlin
private enum class SettingsTab(val labelRes: Int) {
    STATE, TIMING, SURFACES, SCHEDULE, DIAGNOSTICS
}

fun showHideContactsSettings(activity: Activity) = showComposeSheet(activity) { dismiss ->
    HideContactsSettings(onClose = dismiss)
}
```

| Tab | 内容 |
| --- | --- |
| 状态 | 总开关、设置页开关、隐藏列表、设置指令 → 「外观」组：液态玻璃 / 莫奈取色 |
| 时机 | 卡1：离开隐藏、判定延时、息屏隐藏；卡2：长按/三击及判定时长、显示/隐藏指令、两条提示文案 |
| 隐藏面 | 六个可折叠 `GroupCard`，圆点汇总 |
| 定时 | 定时列表 + 新增（HH:mm） |
| 诊断 | `DiagnosticsBlock(sheetStyle = true)`，嵌卡片不重复标题 |

### 10.4 两个真实外观开关

- 存储：`ui_liquid_glass`、`ui_monet_color`，写在 MMKV（`MULTI_PROCESS_MODE`）。
- 状态：`Appearance` 用 Compose snapshot state，**切换即重绘**，不用重开弹窗。

```kotlin
object Appearance {
    const val KEY_LIQUID_GLASS = "ui_liquid_glass"
    const val KEY_MONET_COLOR = "ui_monet_color"

    var liquidGlass by mutableStateOf(
        runCatching { Prefs.getBool(KEY_LIQUID_GLASS, true) }.getOrDefault(true)
    )
    var monetColor by mutableStateOf(
        runCatching { Prefs.getBool(KEY_MONET_COLOR, true) }.getOrDefault(true)
    )

    fun setGlassEnabled(value: Boolean) { ... }
    fun setMonetEnabled(value: Boolean) { ... }
}
```

`runCatching` 的原因：模块自身进程读不到微信的 MMKV，而 App 端也用了 `SheetCard`（会读 `Appearance`），必须容错。

- 液态玻璃 OFF → `Surface` 实心、无描边、`tonalElevation = 3.dp`。
- 莫奈取色 ON → `dynamicLightColorScheme` / `dynamicDarkColorScheme`（API 31+）；OFF → 回退固定靛蓝（暗 `#8B96F2` / 亮 `#4E5BCE`）。

### 10.5 徽标（ON / 跟随壁纸）

`SwitchRow` 新增可选参数：

```kotlin
fun SwitchRow(
    label: String,
    description: String? = null,
    initialChecked: Boolean,
    onChange: (Boolean) -> Unit,
    badge: String? = null,     // 新增
)
```

- 液态玻璃：`ON` / `OFF`
- 莫奈取色：`跟随壁纸` / `固定靛蓝`

徽标文案由父级读 `Appearance` 的快照状态生成，所以切换后立即变化。

### 10.6 App 端（模块进程）

`ui/MainActivity.kt` 重写为 V7：

- 英雄卡：圆环图标 + `xhide` + 「按界面隐藏指定联系人」
- 单个 CTA：「打开微信里的密友设置」
- 「打开方式」卡：① 点按钮跳转 ② 输入框打 `#set`
- 「日志」卡：`Android/data/com.tencent.mm/xhide/logs` + 判定说明
- 版本号小字居中

**没有**外观开关、名单、隐藏面、触发方式说明。

### 10.7 联系人选择器适配抽屉

原实现 `LazyColumn(heightIn(max = 420.dp))` 在 62% 抽屉里会把底部按钮挤出屏幕。改为：

```kotlin
Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
    ...
    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) { ... }
    Row { /* 重新读取 / 取消 / 保存 */ }
}
```

注意：`LazyColumn` 与 `Column(verticalScroll)` 同方向嵌套会抛异常，所以选择器**不能**包在 `SheetPane` 里。

### 10.8 本次新增字符串（15 条）

```
tab_state / tab_timing / tab_surfaces / tab_schedule / tab_diagnostics
settings_appearance_sub
appearance_state_on / appearance_state_off
appearance_follow_wallpaper / appearance_fixed_indigo
main_hero_tagline / main_how_to_title / main_how_to_text
main_log_section / main_log_card_text
```

---

## 11. 代码模式与硬性约束

### 11.1 Compose 行的状态规则

> 一个显示存储值的行，值必须放在本地 Compose 状态里，并在写入存储的同一时刻更新本地状态。

原因：`Prefs.prefOption` 委托没有 snapshot key，直接读**能编译但永不重绘**。

`TextEditRow` 的修复形态：

```kotlin
var shown by remember(current) { mutableStateOf(current) }
ValueRow(label, shown, onClick = { open = true })
// 确认时
onSave(draft); shown = draft; open = false
```

### 11.2 命名冲突

`var x by mutableStateOf(v)` 会生成 `setX`。不要再手写 `fun setX(...)`，改用 `setXEnabled` 这类名字。

### 11.3 嵌套滚动

- `Column(verticalScroll)` 内禁止放同方向 `LazyColumn`。
- 抽屉的每个 Tab 用独立 `SheetPane`，Tab 之间互不影响滚动位置。

### 11.4 动态 resId

- 负数 resId 必须与其他模块隔离（xhide 用 `-20000` 起，WCS 用 `-2000` 起）。
- 文案通过 `getString` hook 按 resId 查表，撞号会串文案。

### 11.5 通知 Feature 双进程

`HideContactsNotifications` 必须同时注册在 main 与 push，否则锁屏/后台推送走 push 进程时不会被拦。

### 11.6 提交规范

- 一个提交只做一件事，commit message 说清"为什么"而不只是"做了什么"。
- 未验证通过的改动不推。
- 设计稿、临时截图、验证脚本不进仓库（`.workbuddy/` 已忽略）。

---

## 12. 环境、工具与常用命令

### 12.1 路径

| 用途 | 路径 |
| --- | --- |
| adb | `D:\android-sdk-lite\platform-tools\adb.exe` |
| 模块日志 | `/storage/emulated/0/Android/data/com.tencent.mm/xhide/logs/xhide-YYYY-MM-DD.log` |
| 本地产物 | `dist/xhide-<sha>.apk` |
| 设计稿 | `.workbuddy/designs/*.html` |
| 临时文件 | `.workbuddy/tmp/` |

> 用户明确要求：**所有工具都放 D 盘**，不要装到 C 盘或项目临时目录。

### 12.2 adb 常用

```bash
ADB="D:/android-sdk-lite/platform-tools/adb.exe"

# 装包
"$ADB" install -r dist/xhide-7c27bd8.apk

# 查看已装版本
"$ADB" shell dumpsys package dev.sherry.xhide | grep -m1 versionName

# 带参数拉起微信并直接弹设置页
"$ADB" shell am force-stop com.tencent.mm
"$ADB" shell am start -n com.tencent.mm/.ui.LauncherUI \
  --ez dev.sherry.xhide.action.OPEN_SETTINGS true

# 截图（exec-out 比 pull 稳）
"$ADB" exec-out screencap -p > .workbuddy/tmp/shot.png

# 拉日志（注意 Windows 路径转换）
MSYS_NO_PATHCONV=1 "$ADB" pull \
  /storage/emulated/0/Android/data/com.tencent.mm/xhide/logs/xhide-2026-11-07.log .
```

### 12.3 CI 查询

```bash
TOKEN=$(printf 'protocol=https\nhost=github.com\nusername=sherrys8\n\n' \
  | git credential fill 2>/dev/null | sed -n 's/^password=//p')

# 最近运行
curl -s -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/sherrys8/xhide/actions/runs?per_page=5"

# 失败日志
curl -sL -H "Authorization: Bearer $TOKEN" \
  "https://api.github.com/repos/sherrys8/xhide/actions/jobs/<job_id>/logs"
```

### 12.4 本地静态自检脚本（无 compileSdk 时用）

```python
# 资源引用完整性：R.string 引用 vs strings.xml 定义
# 括号平衡：去掉注释与字符串后统计 {} 与 ()
# XML 合法性 + 重名检查
```

HTML 设计稿校验：

```bash
node --check extracted.js     # 脚本语法
python -c "HTMLParser 检查未闭合标签"
```

---

## 13. 当前状态与下一步

### 13.1 已完成

| 项 | 状态 | 证据 |
| --- | --- | --- |
| P2–P8 全量移植 | 完成 | CI 绿 + 真机验证 |
| 设置页入口（拼接链） | 完成 | 真机可见 xhide 行 |
| resId 隔离 | 完成 | 不再显示 WcS 文案 |
| 长按 / 三击 | 完成 | 日志 `title gestures attached` |
| 设置页开关 | 完成 | 开关即生效 |
| 诊断分级 | 完成 | 底部不再标红 |
| `TextEditRow` 即时刷新 | 完成 | 已随 `7c27bd8` 前序提交 |
| V7 两个外观开关 | 完成 | `8ed6814` |
| V7 整版布局（抽屉 + 5 Tab + 状态组） | 完成 | `7c27bd8`，CI 绿 |
| App 端 V7 版式 | 完成 | 同上 |

### 13.2 待验证

- 真机实际观感：62% 抽屉、Tab 切换、组卡片折叠、玻璃/取色开关联动。
- 小屏机型（如 720p、刘海屏）上抽屉高度与键盘弹出时的表现。
- 深色/浅色两种系统主题下的对比度。

### 13.3 已知取舍

- **弹窗动画被关闭**（`setWindowAnimations(0)`）：默认动画是从中心缩放，与底部抽屉不匹配；做自定义 slide-up 需要模块资源里的 anim/style，暂未引入。
- **玻璃模糊是反射调用**：`setBackgroundBlurRadius` 不在公开 SDK，失败时只剩半透明 + 描边，视觉略平。
- **莫奈取色依赖 API 31+**：低版本自动回退靛蓝，开关仍可切换但不产生取色效果。
- **诊断信息是快照**：进入 Tab 时读取，不自动刷新。

### 13.4 下一步建议

1. 真机验收 V7，重点看抽屉比例与两行外观开关是否首屏可见。
2. 如果比例不合适，只需调 `HostDialog.kt` 里的 `0.62f` 一个数。
3. 若要做滑入动画，在 `res/anim/` 加 `translate` 并在 `values/styles.xml` 定义窗口动画样式。
4. 可考虑把「隐藏面」的圆点改成可点击直接全开/全关该组。

---

## 附录 A：关键文件索引

```
app/src/main/java/dev/sherry/xhide/
├── boot/
│   ├── Boot.kt                    启动装配、诊断出口
│   └── SettingsEntryPoint.kt       设置页入口（#set 指令、跳转）
├── core/
│   ├── Boot.kt / DexResolve.kt     方法解析与诊断
│   ├── Prefs.kt                    MMKV 封装
│   ├── ProcessType.kt              进程判定
│   └── Registry.kt                 Feature / Service 装配
├── feature/
│   ├── HideContacts.kt             核心状态机与指令
│   ├── HideContactsSettings.kt     设置抽屉（V7）
│   ├── HideSurfaces.kt             开关枚举与分组
│   ├── HideContactsLists.kt        列表层过滤
│   ├── HideContactsSearch.kt       搜索 / FTS
│   ├── HideContactsMoments.kt      朋友圈
│   ├── HideContactsHomeDot.kt      标题栏红点
│   ├── HideContactsExtraSurfaces.kt 其他入口
│   ├── HideContactsVoip.kt         通话
│   ├── HideContactsNotifications.kt 通知（main + push）
│   ├── HideContactsProfile.kt      资料页
│   ├── HideContactsBlock.kt        访问控制
│   ├── HideContactsSchedule.kt     定时
│   └── SqlRules.kt                 SQL 规则集
├── host/
│   ├── Database.kt                 双通路 SQL 挂载
│   ├── SettingsPage.kt             设置页行注入（拼接链）
│   └── Conversation.kt             会话相关 hook
└── ui/
    ├── HostDialog.kt               对话框 / 底部抽屉
    ├── Sheet.kt                    V7 组件（Scaffold/Card/Group/Label）
    ├── Widgets.kt                  Section / SwitchRow / ValueRow / TextEditRow
    ├── Diagnostics.kt              诊断渲染
    ├── ContactPicker.kt            隐藏名单选择器
    ├── Theme.kt                    Appearance + XhideTheme
    └── MainActivity.kt             模块 App 主界面（V7）
```

## 附录 B：提交清单（按时间）

```
c792c9d  P2-P8 全量移植 + 修设置页入口与 WcS 抢槽
201f3b1  stub 的 VoipForegroundService 补 onBind
ae248ab  reflekt 结果调钩子缺 .self
55fade8  补三处编译错（import / 接收者 / 别名）        ← 首次全绿
854d84a  设置页行改拼接而非弃槽
6736f40  修设置页标题撞号与手势首帧失败
a3205eb  手势改 Toolbar 结构判据 + 新增设置页开关
bd3bdb1  HideContacts.kt 补 ViewGroup import
6e128ac  诊断区区分「预期缺失」与「真错误」
2e59d94  V7 外观开关落地（液态玻璃 / 莫奈取色）
8ed6814  修 Compose 委托属性 setter 签名冲突
7c27bd8  V7 整版布局落地（62% 抽屉 + 五 Tab + 状态组）
```

## 附录 C：设计稿清单

```
.workbuddy/designs/
├── ui-design-v1-紫粉渐变白卡.html
├── ui-design-v2-深色玻璃拟态.html
├── ui-design-v3-亮暗对比-液态玻璃.html
├── ui-design-v4-单色玻璃.html
├── ui-design-v5-石墨靛蓝.html
├── ui-design-v6-莫奈取色.html
└── ui-design-v7-状态组外观开关.html      ← 已落地
```

---

_本文档由会话过程整理，所有提交哈希与 CI 结论均来自仓库实际记录；设计稿版本按用户反馈顺序编号，V4/V5 为被否版本，保留以记录取舍过程。_
