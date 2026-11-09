# xhide — 微信密友独立模块

单一功能产品：把「隐藏联系人（密友）」从 WcS 里拆出来，做成可以单独安装的 Xposed 模块。

## 规格与事实来源

- 规格文档：`D:\1\ZcodeData\WCS\docs\development/hide-contacts-reference.md`（28 个隐藏面、53 处挂点、10 条 SQL 规则、触发/恢复九条、偏好键总表、已知限制清单）。
- 行为事实来源：WCS 分支 `d75ee97c` 的实现。**那些代码是 2026-11 一轮轮真机试出来的**，本文档下面的对齐规则不是风格建议。

## 语义对齐优先于代码审美

1. prefKey、默认值（所有隐藏面默认关闭）、三态模型（`hide_away_hidden` 落盘、`temporarilyShown` 只活在主进程内存）必须与文档一字不差。功能总开关的存储键就是 technicalId，**改这个字符串等于丢用户配置**。
2. DexKit 匹配的**字符串锚点照搬**，混淆类名（`ka5.b0.g`、`dk5.n0.q`、`fb4.z0.D0`、`jk5.o4.e7`）只作为文档性引用出现，主路一律按形状/内容寻址。改任何 matcher 判据都要同时 bump `DexResolve.SCHEMA`，否则缓存会留着旧答案。
3. `hookBefore` / `hookAfter` 的选择、优先级数值（通知抑制=100）、`ZIDL_FBV` 必须 hookAfter、两个 accept 方法要分开写（返回类型不同，桥不做基本类型装箱）——这些都是结论，不是可重新设计的空间。
4. 三处破坏性代价（拍一拍直接丢行、未读角标靠标已读、按标签群发收不到）与文档 §10 的 11 条已知限制**原样继承并写进界面文案**。不假装修好。
5. 注释只写「为什么」（隐藏的约束、降级方向的选择、真机事故），不写「这是什么」。

## 架构决定

- **UI 只画在微信进程内**。名单与开关存在微信的 `filesDir/mmkv`，模块自己的进程读不到，所以 `MainActivity` 不做任何偏好读写，只负责带一个 extra 重新进微信，由 `SettingsEntryPoint` 在 `LauncherUI` 上弹对话框。WCS 那套 600 行借壳 Activity 层没有搬过来。
- 严格 Dex 委托保持 WCS 的 fail-closed：任一严格委托解析失败 ⇒ 该功能整体不启动，并在设置页「诊断」区列出未解析项（新模块没有 WCS 的 Dex 修复弹窗，静默失效不可接受）。
- 不搬的东西：KSP 全功能注册表、SafeMode、云端 Dex 报告、i18n 子系统（仅 zh）、`ContactSelectors`+`ConversationAggregation`+`ConversationGrouping`（名单选择页自己写 `rcontact` 查询）、zygisk/rust/go/proot/扩展包/scripta/arsc 补丁。
- 与 WcS 同装时会双份改写会话列表等同一条查询。**测试期在 WcS 里关掉「隐藏联系人」**。
- **设置页入口与 WcS 的「设置模块入口」抢槽，已修**（2026-11-07 真机确认 + 日志定性）：WcS 的落点是 `parentGroup=SettingGroupMain, frontItem=SettingAdditionHeaderSearch`，并且两边都 hookBefore 覆写 `SettingGroupPersonalInfo` 的 location——那是个单槽位，后注册者覆盖前者，两模块同装只剩一行、下面整列不渲染。xhide 的修法：**不再碰 PersonalInfo 的 location**，自己那行纯声明式锚到 `frontItem=SettingGroupPersonalInfo`（`SettingsPage.buildEntryClass`）。两个模块同装时各占各的锚点，可以共存；不要改回去。
- **负数 resId 基址不能与 WcS 撞**：两边都从 `-2000` 起分配动态字符串 id，两模块的 getString 钩子在 LSPosed 链上先到先答，结果 xhide 的行渲染成了 WcS 的标题（2026-11-07 真机截图实锤：两行全叫「WcS 设置喵」）。xhide 基址已挪到 `-20000`；别改回去。
- **设置页行必须「拼接」不能「弃槽」**：宿主只在「真实组的 location 指向外部行」时才摆位，光声明 frontItem 行会消失。xhide 用 hookAfter 在 WcS 的 hookBefore 覆写之后读终值，把自己的行锚到它、再让 PersonalInfo 指向自己（search→WcS→xhide→PersonalInfo 链）。**854d84a+6736f40 已真机验证**：设置页出现 xhide 行（用户 2026-11-07 21:00 确认）。
- **主页标题不能用 findViewById 认**：主页有多条 `android.R.id.text1`（标题栏 + 搜索行），树序会拿到搜索行那条，长按/三击因此打在错的 View 上。手势与标题栏红点共用同一结构判据：必须从 androidx Toolbar 下来、取窗口 y 最小的那条；且首次 resume 时视图树未挂上，要 400ms×8 重试。
- **通知抑制是独立 Feature（main+push）**：`HideContactsNotifications`，`defaultEnabled=true`、不出现在设置页；判活全读 MMKV（`Prefs` 是 MULTI_PROCESS 模式，:push 可读），不碰 `temporarilyShown`。渠道名 `xhide_hidden_alert`、通知 id `0x5AC6`。
- **provider 级 API 不搬**（WcS 的 `WeContactPrefsScreenApi`/`WeStartActivityApi`）：前者只有 click-gate 兜底一个消费者，xhide 按注释写明降级方向（行藏不掉就可见可点）；后者的两条 `startActivity` 钩子直接内联在 `HideContactsBlock`。
- **入口只有 libxposed 一条**（`META-INF/xposed/{module.prop,java_init.list,scope.list}` + `Entry : XposedModule`），没有 `assets/xposed_init`。这是按 WcS `standard` flavor 的做法选的方案（libxposed 规范方向、`staticScope` 少一步手勾作用域），**不是因为 legacy 入口不工作**：真机上带 `assets/xposed_init` 的那版 APK 确实注入过微信主进程和 `:appbrand*`。
- 判断"有没有注入"只看模块自己的日志（`logcat` 里的 `xhide/Startup: attached process=...`）。`/data/adb/lspd/config/modules_config.db` 在这台机器上**不是当前注册表**，grep 不到包名不代表没注册——我犯过一次这个误判，别再拿它当依据。
- 产品名一律 **xhide**（`BuildConfig.TAG`、logcat 前缀 `xhide/…`、日志目录 `/storage/emulated/0/Android/data/com.tencent.mm/xhide/logs/`），不要写「微信密友」。

## 构建约束（CI 实测，别再重新踩）

- AGP 9.3.2 自带 Kotlin 支持：**app 模块不能显式 apply `org.jetbrains.kotlin.android`**，Gradle 会直接失败并提示 "Remove the plugin"。`kotlin("jvm")` 只用在 `libs/reflekt`。
- `com.android.base` 没有独立的 plugin marker，不能在根工程按版本申请；stub 模块只需要 `com.android.library`。
- libxposed 元数据必须显式合并进 APK：`packaging.resources.merges += "META-INF/xposed/*"`，否则三个文件被当成重复资源丢弃，模块又变回"不在名单里"。
- 签名块里的 `storeFile` 一类名字要加下划线前缀：非限定名会在 `SigningConfig` 属性和同名局部变量之间摇摆。
- 钩子回调是 `HookParam.() -> Unit`（带接收者）：一律直接写 `thisObject` / `args` / `result`，写成 `{ param -> }` 会在 `runCatching` 里推不出类型。
- 原生库（`dexkit`、`mmkv`）必须按绝对路径从模块 APK 的 `lib/arm64` 目录加载——微信进程里 `System.loadLibrary` 找的是宿主自己的搜索路径。**因此 `packaging.jniLibs.useLegacyPackaging = true` 是硬要求**：默认打包不解压 .so，那个目录会是空的（真机实测：装完 `lib/arm64/` 只有 `.` 和 `..`），dexkit 与 mmkv 一起加载失败。
- **宿主方法的 stub 必须连返回类型一起照抄**：`com.tencent.wcdb.database.SQLiteDatabase.rawQuery(String, Object[])` 的绑定参数是 `Object[]`（不是 `String[]`），返回类型是 `com.tencent.wcdb.Cursor`（不是 `android.database.Cursor`；该接口继承 android 的 Cursor，所以拿回来的引用可以按 android 接口用）。ART 解析 `invoke-virtual` 时把返回类型也算进描述符，两处任写错都编译得过、真机 `NoSuchMethodError`。查询失败必须往外抛，不能返回空表——否则联系人选择页表现成"没有可隐藏的联系人"。
- **冷启动时别在 onCreate 里弹对话框**：那一刻 LauncherUI 还可能被微信换掉，窗口 token 失效会抛 `BadTokenException`。挂起标记，等 `onActivityResumed(LauncherUI)` 再弹（这也顺带满足"资源与主题就绪"）。
- **隐藏平台类也要走 `libs/stubs`**：`android.app.ActivityThread`（前后台判定与 `getTopMostActivity` 要用）不在 android.jar 的公开 API 里，直接 import 是 `Unresolved reference`，只能像宿主类那样放一份 compileOnly stub。同理 `com.tencent.wcdb.database.SQLiteDatabase`。
- **包号不能是 0x7f，也不能是 0x69**：`Startup` 启动时断言 `res_inject_success` 的包号不是 0x7f；不加 `--package-id` 就会在微信进程内解析不到自己的字符串资源。**0x69 实测也不够用**——微信自己还加载了一个同样声明 0x69 的包，而 AssetManager 解析一个 id 时是**把所有声称该 id 的包挨个试**的，于是我们约四分之一的字符串 id 落到了那个包的文件型条目上，`getString` 返回的是 `res/HQ.xml` 这种资源路径而不是文案（真机设置页截图可见）。现在用 **0x64**。要换包号，先看设置页每一行文字是不是中文。
- 收体积分两阶段：**阶段 1 = 只 shrink 不混淆**（已开 `isMinifyEnabled` + shrink resources，规则 `app/proguard-rules.pro` 里 `-dontobfuscate`）。DexResolve 缓存键取的是委托属性的运行时 `KProperty.name`，libxposed 入口按名加载，改名只在真机才暴露，CI 抓不到——所以混淆单独放阶段 2，真机验证过阶段 1 的 APK 之后再议，届时要给 Entry、ContentProvider 出口和 `@Serializable` 模型留 keep 规则。
- CI 两个 job：`build.yml` 的 `build`（`assembleRelease` + 四个 `KEYSTORE_*` secret，复用 WcS 的 `my-release-key.jks`）→ `upload-telegram`（本地 `telegram-bot-api` 容器投递 APK，需要 `TELEGRAM_TOKEN` / `TELEGRAM_CHAT_ID`，可选 `TELEGRAM_MESSAGE_THREAD_ID`；这两个 secret 没配时该 job **故意判失败**，不静默跳过）。判真绿 = `build` 成功 **且** telegram 返回 `"ok":true`。取产物仍可 `gh run download -R sherrys8/xhide -n xhide-apk`，但走 GitHub 直连很慢（实测 ~1 MB/分钟），所以优先用 Telegram 那条。

## 验证路径

这台机器没有 Android SDK：代码只能落盘 → `git push` → GitHub Actions `build.yml` 出 APK → 真机装 LSPosed 作用域微信验证。CI 只证明**能编译**，不证明功能生效；每个面都要真机读一次日志。日志目录 `/storage/emulated/0/Android/data/com.tencent.mm/xhide/logs/`，保留 3 天。

## 明确不做的东西（别被"补全"回来）

- **`parentRef='hidden_conv_parent'` 一次性迁移不搬**。那是 WcS 里清理老版本自己打的会话标记、且要避让「显隐全部对话」功能写的同一个标记；xhide 既没有老版本用户，也没有那个邻居功能，照搬只会去清别人的数据。
- 群聊免打扰不做。名单里只有个人联系人（查询就把 `%chatroom` 排掉了），而群的静音是完全不同的服务端操作。
- 隐藏面开关按实现进度逐组出现，不预先摆一排拨了没反应的控件。

## 分期

P0 骨架与引导 → P1 状态机与名单 → P2 SQL 通路 → P3 装配层 → P4 朋友圈与红点 → P5 通话与通知 → P6 访问控制 → P7 定时 → P8 逐条对齐审计。P0 不通，后面全废。

## 移植进度（2026-11-08 校正：已提交、CI 全绿到 `7c27bd8`）

- **P2~P7 已全部按 WCS 分支 `d75ee97c` 移植**：SqlRules（10 条 wrapper 规则 + FTS + 朋友圈 feed/评论改写，判据一字不差）、Lists/Search（MvvmList、群成员、收藏、视频号点赞、标签存储层、FTS 段+行视图、两个 FTS 任务）、Moments（红点 KV 68377、D0/d1 双链 strip、详情页三腿、分组徽标谓词）、ExtraSurfaces（最近转发两腿、存储空间 notifyDataSetChanged、状态重建）、Voip（VoIPMP 四钩 + multitalk + 记录三条 + legacy 栈）、Notifications（dealNotify + LightPush，独立 Feature）、Profile（行开关 + 验证页拦截）、Block（startActivity 内联 + onCreate finish）、Schedule（AlarmManager + catch-up，kotlinx-serialization）。
- **编译判据只有 CI**：本机 SDK 只有 android-34，compileSdk=37 装不了平台。上面这批**已经推上去并全绿了**（`55fade8` 首次全绿 → `7c27bd8` V7 布局，中间 `a3205eb`/`2e59d94` 两次编译失败已修）。完整状态表与待验证项见 `docs/development/xhide-session-record.md` §13：那份记录里还欠的是真机观感（62% 抽屉比例、Tab 切换、组卡折叠、两行外观开关联动）、小屏/刘海屏、以及深浅两套主题的对比度。
- 设置页 28 面开关已按 SurfaceGroup 分组接线；定时 UI 是极简版（每天 HH:mm + SHOW/HIDE，ONCE 只有存储层支持、无 UI）。
- 已知降级：Profile 的 click-gate（WeContactPrefsScreenApi）没搬；ScheduleUi 的 527 行编辑器没搬；`FTS5MetaSOSHistory` 等越界面明确不在范围。
