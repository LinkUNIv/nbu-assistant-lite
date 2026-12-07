# 开发与发版

本文件面向维护者。使用者请看 [`../../README.md`](../../README.md)。

---

## 版本规则

版本号 `主.次.修订`：

| 位 | 含义 |
|---|---|
| 主 | 架构级或不兼容变更 |
| 次 | 新增功能模块 |
| 修订 | 修 bug、文案、样式、微调 |

`versionCode = 主 × 10000 + 次 × 100 + 修订`，每版必须递增，否则无法覆盖安装。

- 小改动**只递第三位**，不要动第二位
- **主位变更必须明确确认**，不自行决定
- 不主动升到 `1.0.0`：功能成型后仍用 `0.x` 迭代，除非明确要求

版本名带通道后缀：`0.30.9` / `0.30.9-Preview` / `0.30.9-Debug`。

---

## 三个通道

包名互不覆盖，可同时安装：

| 通道 | 包名 | 应用名 | 图标 | debuggable |
|---|---|---|---|---|
| 正式 | `app.nbult.lite` | 宁大助手 Lite | 蓝 | false |
| 预览 | `app.nbult.lite.preview` | 宁大助手 Preview | 粉红 | false |
| 调试 | `app.nbult.lite.debug` | 宁大助手 Debug | 灰 | true |

- 预览版与正式版同为 `debuggable=false`，可用于与调试版进行性能对照；实际编译和优化程度由运行环境决定
- 正式包名**永久固定**：改了已装用户数据就断代
- 调试入口用 `BuildConfig.BUILD_KIND`（`release` / `preview` / `debug`），不要用 `BuildConfig.DEBUG`

---

## 构建环境

| 项 | 版本 |
|---|---|
| JDK | 17 |
| Android SDK | Platform 36、Build-Tools 36.0.0 |
| Gradle | 8.11.1（wrapper 已固定） |
| AGP | 8.9.1 |
| Kotlin / Compose 编译器 | 1.9.24 / 1.5.14（不升 Kotlin 2.0） |
| minSdk / targetSdk / compileSdk | 24 / 36 / 36 |

```bash
./gradlew :app:assemblePreview   # 预览包
```

> **本机构建卡死（2026-11-16 起）**：`compilePreviewKotlin` 连续两次 10 分钟无输出，
> 内存充足、`gradle --stop` 无效、`-Dkotlin.compiler.execution.strategy=in-process` 同样卡。
> 临时绕法：**先推 main 让 CI 编译**（CI 一直正常），绿了再打标签。
> 遇到类似症状先怀疑编译进程被环境阻断，不要改代码。

```bash
./gradlew :app:assembleDebug     # 调试包
./gradlew :app:assembleRelease   # 正式包，必须配置固定签名
```

**测试也要在 ASCII 路径跑**：含中文的项目路径下 `:app:testPreviewUnitTest` 会全部报
`java.lang.ClassNotFoundException`（classpath 里的中文把类加载搞坏），而 `assemblePreview`
不受影响。所以单测请在 `/c/tmp/…` 这类纯 ASCII 目录跑，或用 CI。

**路径要求**：`gradle.properties` 里有 `android.overridePathCheck=true`，用于在含非 ASCII 字符的路径下构建
（AGP 默认拒绝）。更稳的做法仍是把项目放在纯 ASCII 路径下。

> **单元测试必须用纯 ASCII 路径（实测踩坑，2026-11-02）**
>
> 在含中文的路径下（如 `C:/Users/xxx/WorkBuddy/风华宁大优化版本/`）跑
> `:app:testDebugUnitTest` / `:app:testPreviewUnitTest`，**5 个测试类全部
> `initializationError` + `ClassNotFoundException`**，且报的是测试类自己找不到。
>
> 现象容易误判为代码问题：`app/build/tmp/kotlin-classes/<variant>UnitTest/` 里
> `.class` 明明存在，但 test worker 的运行时 classpath 里没有它。
> `android.overridePathCheck=true` 只绕过 AGP 的路径检查，**绕不过 test worker 的类加载**。
>
> 把同一份源码 `git archive` 到 `C:/tmp/nbu-ascii` 后重跑，19 个测试 0 失败、出包正常。
>
> 结论：**本机出包一律在纯 ASCII 路径下构建**。中文路径下出现测试全红，先换路径再怀疑代码。
> CI 不受影响 —— runner 的工作目录本来就是 ASCII。

**targetSdk 36 起系统强制边到边**：内容避让由 `Scaffold` 与 `NavigationBar` 消费 systemBars inset，
不要在根布局再叠一层 padding；系统栏图标明暗由 `MainActivity` 的 `enableEdgeToEdge()` 负责。

**签名**：正式版使用固定发布密钥。通过未入库的 `local.properties` 配置
`nbult.storeFile`、`nbult.storePassword`、`nbult.keyAlias`、`nbult.keyPassword`，
或使用对应的 `NBULT_STORE_FILE`、`NBULT_STORE_PASSWORD`、`NBULT_KEY_ALIAS`、`NBULT_KEY_PASSWORD` 环境变量。
密钥、密码和本机配置禁止提交；正式版后续升级必须复用同一签名。
本次本地正式签名指纹见 `docs/releases/v0.35.13-signing.md`。

GitHub 正式标签 `v<版本>` 使用专用 Secrets：`NBULT_RELEASE_KEYSTORE_BASE64`、
`NBULT_RELEASE_KEYSTORE_PASSWORD`；可选 `NBULT_RELEASE_KEY_ALIAS`（默认 `nbult`）与
`NBULT_RELEASE_KEY_PASSWORD`（默认与 store 密码相同）。必须对应本次正式 APK 的同一密钥。
预览通道继续使用原来的 `NBULT_KEYSTORE_BASE64` 和 `NBULT_KEYSTORE_PASSWORD`，不要替换原预览密钥。

---

## 出包与归档

```bash
tools/archive-release.sh preview       # → dist/archive/v<版本>-Preview/
tools/archive-release.sh debug -f      # → dist/archive/v<版本>-Debug/（-f 覆盖）
```

归档内容为 APK + 源码快照 + SHA-256 + `RELEASE.md` 记录。

- **`dist/` 不入库**，二进制走 GitHub Release 分发
- 每次版本变更同步更新根目录 `CHANGELOG.md`，并用 `grep -c "^## v<版本> "` 校验条目唯一
- 改完文档或 JSON 一律用 grep 复核，不要只相信脚本返回值

---

## 行尾与远端同步

**仓库里一律 LF**，由 `.gitattributes` 的 `text=auto eol=lf` 固定。

起因是一次事故：本机是 Windows，编辑器写出 CRLF；而这台机器 `git push` 长期不通，
提交改走 GitHub API 直推 —— API 不走 git 的换行转换，于是 39 个文件以 CRLF 进了仓库。
后果有两个：本地 `core.autocrlf=true` 把每个文件都当成「改过」，`git status` 永远脏；
`tools/*.sh` 带 CRLF 在 Linux 或 CI 上会以 `bad interpreter` 直接失败。

所以：**通过 API 直推时，文件必须先转成 LF**（用 Python 写文件要带 `newline="\n"`）。

本地与远端对齐用 `tools/sync-remote.sh`：带重试地 fetch、硬重置、清掉远端已删除的标签。
**API 直推之后必须跑一次** —— 否则本地 HEAD 落后，下次改文件是拿旧版本打底，
提交里会把别人的改动一起回退掉。

---

## CI

`.github/workflows/build.yml`：

- 普通推送/手动触发构建固定签名 Preview，PR 构建 Debug（无需仓库签名 Secrets）。
- 正式标签 `v0.35.13` 构建 Release；预览标签 `v0.35.13-Preview` 构建 Preview。
- 标签必须与代码版本和通道一致，运行单元测试后构建，并验证签名。
- 标签发布先创建草稿、上传 APK / SHA-256 / manifest，再正式发布；正式通道不标记 prerelease。
- APK 放 Release 附件，不放源码目录；mapping 作为构建产物保存供维护者排查崩溃。

两个已经踩过的坑，改这块前先看：

1. **不要用 `android-actions/setup-android`。** 它内部会执行 `sdkmanager "tools"`，
   而新版 SDK 仓库已移除 legacy `tools` 包，直接以 `Failed to find package 'tools'` 失败。
2. **`sdkmanager` 不在 runner 的 PATH 上。** 需按 `$ANDROID_SDK_ROOT` 用 `find` 定位可执行文件，
   装完组件后再把路径写回 `GITHUB_ENV` 供 Gradle 使用。

---

## 资源包

校历、入口配置、资讯抓取规则不只存在于 APK 里：`filesDir/pack/<版本>/` 可以放一份下载来的覆盖版，
读取时优先用它，没有就退回 `assets/`。这样改数据不必发版。

自 0.38.7 起，**应用里只剩宁波大学**（`assets/schools/index.json` 一条 + `nbu/rules.json`），
其余学校及其全部内容都由资源包提供。内容源在仓库的 `pack-src/`，**不是 `assets/`** ——
`assets/` 里放的是空壳（见 0.38.4 起的约定：APK 不内置内容）。

| 文件 | 内容 | 读取处 |
|---|---|---|
| `schools/index.json` | 学校清单，可增可删 | `SchoolCatalog.entries` |
| `schools/<id>/rules.json` | 该校的解析规则（正则、PDF 参数、能力开关、域名、推迟上课） | `SchoolCatalog.rules` |
| `schools/<id>/calendar.json` | 该校学年、假期、作息、官方校历原图 | `CalendarRepository` |
| `schools/<id>/news.json` | 该校资讯栏目与抓取规则 | `NewsSources` |
| `schools/<id>/portal.json` | 该校入口链接与分类 | `PortalCatalog` |
| `calendar/nbu_calendar.json` | 宁大校历（沿用旧路径，保持不变） | `CalendarRepository` |
| `portal/entries.json` / `news/sources.json` | 宁大的入口与资讯（沿用旧路径） | `PortalCatalog` / `NewsSources` |

| 项 | 位置 |
|---|---|
| 发布源 | 仓库的 `packs` 分支（**不是 main**，否则每次发资源都会触发一次 APK 构建） |
| 客户端地址 | 写死在 `ResourcePackChecker`：清单走 Contents API，文件走 raw → jsDelivr |
| 清单 | `packs/latest.json`；文件在 `packs/<version>/<path>` |
| 落地 | `filesDir/pack/<version>/`，`state.json` 记录当前生效版本 |
| 发布（远程） | `tools/publish-pack.sh [版本号]`；`git push` 失败会自动改走 `tools/push-pack-via-api.py` |
| 发布（本地） | `tools/publish-pack.sh --local [版本号]` + `tools/push-pack-local.sh` 推进调试版 |

清单格式：

```json
{
  "version": 202610311135,
  "schema": 1,
  "updatedAt": "2026-10-31T11:35:53+08:00",
  "notes": "这次改了什么，会显示在调试面板里",
  "minAppVersion": 3400,
  "files": [{ "path": "portal/entries.json", "sha256": "…" }]
}
```

五条不能改的规则：

- **版本号只升不降**。`yyyyMMddHHmm`，客户端拒绝比本地旧的包
- **`schema` 是结构版本，只在结构变时 +1**。App 只认到自己支持的那一版，超了整包跳过。
  新增可选参数**不动**它 —— 那是"内容热更"赖以成立的前提
- **`minAppVersion` 是 App 版本门槛**。包里用了某个新功能就抬高它，旧版整体跳过，不做部分应用。
  `publish-pack.sh` 会在 `schema` 变大时**自动**把它抬到当版 `versionCode`；显式传
  `PACK_MIN_APP=` 可以覆盖，但那等于主动选择"向下兼容"，脚本会打警告
- **读取一律走 `ResourcePackStore.readText()`**。直接 `context.assets.open()` 会绕开资源包，
  远程更新对该文件就无效了
- **入口链接与资讯配置单独设卡**（`PackGuards`）。只允许内置域名 + **包内各校 rules 声明的
  `edu.cn` 子域**，非 https 一律拒绝（学校自己那台 http 站点除外）。入口能带用户去站外，
  资讯配置能让应用去请求任意地址 —— 这两处必须卡
- **校验是两遍**：先验 `*/rules.json` 并把它们的域名收进白名单，再验入口与资讯。
  顺序反了，湘潭的入口会被当成「新域名」整包拒绝
- **内置学校不可删改**：`schools/index.json` 可以增学校、可以删非内置学校，
  但 APK 里那条（当前是 nbu）的名称、规则路径、`builtin` 标记都不许被包改动 ——
  否则一个坏包就能把「宁波大学」指到别的规则文件上
- **学校被删要当场生效**：包应用成功后 `ResourcePackChecker` 会调 `SchoolContext.refresh()`，
  当前学校若已不在包内会回退 nbu。只靠冷启动兜底会让用户看到「学校还在、内容空了」
- **抓取规则只放「往哪找」，不放「怎么算」**。`news/sources.json` 里只有选择器、正则与阈值，
  挑正文根节点、去重、日期格式化这些判断留在 `NewsCrawler`。远程包能改的是参数，不是逻辑

失败处理：校验不过、解析不过、写入失败 → 记 `failedVersion`，同版本不再重试，退回内置资源。
网络不通不记版本，下次启动还能再试。

---

## 发版顺序

```bash
# 1) 资源包先上（minAppVersion 与新版 versionCode 对齐）
PACK_MIN_APP=3807 PACK_NOTES="这版改了什么" tools/publish-pack.sh 202611150036

# 2) 提交 main
tools/push-via-api.py "release: 0.38.7 内容改由资源包驱动"

# 3) 打标签触发 CI
tools/mktag.py <完整 SHA> v0.38.7-Preview "一句话说明"
```

先发资源包的理由：新版第一次启动就能取到内容，不会出现「装上先看到空态」。
旧版用户不会误用新包——`minAppVersion` 会让它整体跳过。

**删除文件不能走 API 的树接口。** `git/trees` 传 `sha: null` 会被 GitHub 回
`422 GitRPC::BadObjectState`，两种写法都不吃。正确做法是两步：

```bash
tools/delete-via-api.py <路径> [更多路径…]        # Contents API 逐文件 DELETE
SKIP_DELETIONS=1 tools/push-via-api.py "…"        # 再提交其余改动
```

`push-via-api.py` 遇到本地已删除的文件会直接报错并给出上面那条命令，不会静默跳过 ——
静默跳过的后果是远端一直留着旧文件，CI 打出的包里还是带着已经删掉的东西（0.38.7 的
`assets/schools/xtu` 就是这么险的）。

推完核对三件事：远端逐个文件的 sha256（`raw.githubusercontent` 会偶发 TLS 断流，重试即可）、
`main` 的 HEAD 是你刚提交的那个、Release 资产齐全（APK / sha256 / manifest / mapping）。

---

## 签名

**所有版本使用同一份固定证书，不许退回 `debug` 签名。**

背景：`debug` 签名的密钥是 AGP 在「首次构建」时按机器生成的。CI 每次都跑在全新 runner 上，
于是每次构建都是一把新钥匙 —— 实测 0.33.0 与 0.33.1 的证书 SHA-256 完全不同。
表现是装好一个版本后再装下一个，系统直接拒绝：`INSTALL_FAILED_UPDATE_INCOMPATIBLE`，
界面只显示「安装失败(-7)」和一句「与已安装应用签名不同」。应用内更新器因此从未成功过。

密钥位置与生效路径：

| 环境 | 来源 |
|---|---|
| 本机 | `local.properties` 的 `nbult.storeFile` / `storePassword` / `keyAlias` / `keyPassword` |
| CI | Secrets `NBULT_KEYSTORE_BASE64` / `NBULT_KEYSTORE_PASSWORD`，workflow 里还原到 `$RUNNER_TEMP` |

密钥文件放在**仓库之外**（工作区根目录的 `keystore/nbult-preview.jks`，密码在同目录 `password.txt`），
`.gitignore` 已挡掉 `*.jks`。两边必须是同一把钥匙，否则本地装的包与线上包互相盖不上。

密钥缺失时 `preview` 与 `release` 会退回 `debug` 签名，并在构建日志里打出警告，
CI 则直接失败（`还原签名密钥` 那一步）—— 宁可不出包，也不要出一个盖不上任何既有安装的包。

`CI` 的「校验签名」步骤会把证书指纹打进日志，正常应显示
`CN=NBU Assistant Lite`；若出现 `CN=Android Debug`，说明密钥没生效。

**换密钥等于让所有既有安装无法更新。** 真要换，先确认接受「所有人卸载重装、数据清空」，
并在发布说明里写明。`versionCode` 只能递增，证书不能随便换重新签名同一个版本号。

---

## 变更记录

`CHANGELOG.md` 是唯一的变更记录来源，同时也是应用内「更新日志」页的正文：
构建时由 `copyChangelog` 任务复制到 `build/generated/changelogAssets/changelog/CHANGELOG.md`，
该目录通过 `sourceSets` 注册为 assets 源目录，页面读取后按 Markdown 子集解析。

这意味着 **写 CHANGELOG 就等于写应用内文案**，不需要在 app 里维护第二份。两条注意事项：

- 生成目录属于「源目录」而非任务产物，AGP 不会自动建立依赖。读取它的任务有两类：
  `merge*Assets` 与 lint（`generate*LintVitalReportModel`、`lintVitalAnalyze*`、`lintAnalyze*`）。
  `app/build.gradle.kts` 里已按任务名挂 `dependsOn`，**少挂一个构建会直接失败**，
  报错形如 `uses this output ... without declaring an explicit or implicit dependency`。
- CHANGELOG 会随包分发，体积直接计入 APK。当前全文约 145 KB，压缩后十几 KB；
  如果将来增长到数 MB，再考虑只打包最近若干版本。

解析器只支持本项目实际用到的语法：`## vX.Y.Z[-渠道] — 日期` 分版本、`### ` 作分组、
`- ` 列表、围栏代码块、`**加粗**` 与反引号代码。表格会在解析时拍平为逐行文字，
手机屏宽放不下真正的表格。给 CHANGELOG 加新语法之前，先确认解析器认识它。

**标题必须写 `## v<versionName 原样>`，连通道后缀一起**，从 `build.gradle.kts` 直接复制，
不要凭记忆敲。正则把后缀单独拆进 `channel` 组，丢了它 `displayName` 会退化成 `0.36.0`，
与关于页显示的 `0.36.0-Preview` 对不上；同号双通道并存时更是无法区分。

历史条目的后缀**不要批量补**：全库 144 条标题里有 92 条没有后缀，其中 0.30 以前的 54 条
属于还没有通道概念的阶段，留空才是对的。要补就从 `docs/releases/v<版本>-<通道>.md`
反查，逐条核对 —— 现存 0.35/0.36 的 33 条里，26 条其实是 Debug，只有 3 条是 Preview。
查不到发布说明的一律留空，宁可显示成裸版本号，也不要猜一个通道出来。

---

## 视觉改动先出草图

小组件与资讯卡这类「看得见、但没法用日志验证」的改动，**先在对话里出一张 SVG 草图**，
把内边距、圆角、字号、颜色标在图上，确认后再写代码，实现时严格照图上的数值来。

原因是 0.31.3 与 0.32.x 的经验：小组件的前六轮改动都是「改代码 → 编译三分钟 → 装机 → 截图 → 再改」，
一轮二十多分钟，而参数本身画在图上讨论只需要一分钟。**改的是数值，不是代码**，
用编译验证数值的效率极低。

草图要标出的是可核对的具体值，不是「大概这样」：内边距多少 dp、字号多少 sp、
圆角多少 dp、颜色是哪个十六进制。图与实现不一致时，以图为准改实现。

---

## 出包前先过一版更新说明

**每次出包前，先把 `docs/releases/<tag>.md` 与 `CHANGELOG.md` 对应条目的草稿交给用户过目，
等他改完词句再执行构建与发布。** 不要写完直接打包。

理由：这两份文字会原样出现在 Release 页、应用内更新弹窗和「更新日志」页，
但措辞只有用户自己拿得准 —— 哪些该说、说到什么程度、有没有涉及敏感的表述。
写完就发，等于让用户事后去改一个已经发出去、且应用内更新器可能已经读到的东西。

顺序固定为：写草稿 → 用户确认/改词 → 构建 → 打标签 → 发布。

## 发布说明的写法

`docs/releases/<tag>.md` 既是 Release 正文，也是应用内更新日志的内容。统一按下面的结构：

```
# 0.32.0 Preview

发布日期：2026-10-30

一句话总述。本版做了什么、有没有新增功能。

## 按主题分节

陈述改了什么、改成什么值。

## 已知问题

- 只列使用者会遇到的事
```

四条硬规则：

- **只陈述，不解释动机**。写「条目间距 12 → 2dp」，不写「因为同一条资讯的两行之间
  不该留出与两条资讯之间相当的距离」。理由对写代码的人有用，对读更新日志的人无用。
- **不出现实现细节**：函数名、文件路径、行号、根因分析、对照实验过程，一概不写。
  这些留在 commit message 与 `NOTES.md` 里。
- **不写开发过程**：「顺带清理了 14 处内部段落」「这一版不动界面行为，只改验收工具」
  这类是工作记录。使用者只关心他手上的东西变成了什么样。
- **散文为主**，列表只用于并列项（已知问题、逐条改动）。章节名用名词短语，
  不用「一、二、三」这类序号。

数值可以保留，它是可核对的事实；形容词尽量少用，「更顺滑」「更清爽」这类无法验证。

---

## 代码结构

```
app/src/main/java/app/nbult/lite/
├─ data/db/        Room 实体、DAO、数据库迁移
├─ data/remote/    资讯与校历抓取、服务器校时
├─ data/repo/      课表 / 资讯仓库
├─ data/notify/    上课提醒调度与常驻通知
├─ data/licenses/  开源许可清单（读 assets/licenses/index.json）
├─ data/changelog/ 变更记录解析（读 assets/changelog/CHANGELOG.md）
├─ domain/         时间与周次计算、停课调课合成、提醒规划
├─ parser/         xlsx / docx / rtf / HTML 表格 / 文本网格解析
├─ net/            网络状态监控（三态）
├─ ui/timetable/   固定节次栏 + 分页网格、导入、课程与停课调课编辑
├─ ui/news/        资讯列表与详情
├─ ui/calendar/    校历、官方原图查看器
├─ ui/portal/      校园入口（纯跳转）
├─ ui/nav/         右侧常驻侧栏与进度胶囊
├─ ui/settings/    设置、外观、日志导出、开源许可、更新日志
└─ util/           日志、崩溃捕获、外部链接、帧统计
app/src/main/assets/
├─ calendar/       校历数据（人工结构化的 JSON）
├─ changelog/      构建时由 CHANGELOG.md 复制而来，不手工编辑
├─ licenses/       许可全文与清单
├─ portal/         入口配置（改入口不必改代码）
└─ samples/        虚构样例数据（真实导出件不入库）
```

---

## 相关文档

- [`../../CHANGELOG.md`](../../CHANGELOG.md) — 逐版本变更
- `tools/dump_pdf_words.py` — 导出 PDF 的**带坐标文字**（+ 可选表格线），用于在 PC 上
  调几何算法、生成单测夹具；输出格式与 `app/src/test/resources/pdf/*_fragments.tsv` 一致。
  用法：`python tools/dump_pdf_words.py 报表.pdf --fixture <夹具路径> --rules <线表路径>`
  **导出的是原文，含姓名学号，入库前必须脱敏。**
- [`NOTES.md`](NOTES.md) — 设计取舍与踩坑（**只写「为什么」，操作步骤看本文**）；
  已被推翻的做法统一记在第七节，别照旧笔记开发
- [`PENDING.md`](PENDING.md) — 路线图与未排期事项
- [`ATTENDANCE_BROWSER.md`](ATTENDANCE_BROWSER.md) — 考勤页内置浏览器与签到识别的实现边界
- [`WEBVIEW.md`](WEBVIEW.md) — WebView 内嵌校园页面的参考实现分析与取舍


## 0.35.49 Preview 发布补充

标签为 `v0.35.49-Preview`，发布说明为 `docs/releases/v0.35.49-Preview.md`，GitHub 标记 prerelease，不能标记为稳定最新版。使用 `:app:testPreviewUnitTest :app:assemblePreview`，保留原固定签名配置；正式版与预览版包名不同，用户数据不共享。

**发布后必做：刷新 CDN 缓存。** 清单文件在 `packs` 分支，应用优先读 raw，失败回落 jsDelivr；
而 jsDelivr 对分支内容长缓存十几小时。发布完成后执行 `bash tools/purge-cdn.sh`，
否则旧版客户端会一直读到旧清单、报「已是最新」（0.38.19 之前的老版本没有交叉核对）。

运行 `python tools/package-source.py --output /path/to/source.zip` 打包源码；在 Git 仓库中仅收录已跟踪和未忽略的文件，排除构建缓存、密钥、本机配置、日志和私有样本。不要使用临时 OCR 样本目录作为源码发布资产。构建产物放 GitHub Release，不提交 APK、映射或 ZIP 到 Git 历史。

发布资产应包含 APK、源码 ZIP、映射压缩包、APK SHA-256、`SHA256SUMS.txt` 与 `manifest.json`。签名/清单中的 applicationId 为 `app.nbult.lite.preview`。源码 ZIP 与 APK 必须对应同一提交；重新打包后同步更新校验值。OCR 私有照片真机回归存在未通过项，须在预览说明中保留，不应声称完整实机验收通过。

## 解析适配：先离线复现，再发包

2026-11-22~23 适配中南民大花了 8 个版本，代价来自**在设备上猜**。现在有三个工具，
顺序是：**离线复现 → 定位到层 → 才动代码**。

| 工具 | 用途 |
|---|---|
| `tools/dump_pdf_words.py` | 导出 PDF 的带坐标文字（装 pymupdf 时为精确字形框），生成夹具 |
| `tools/sim/parse_sim.py` | 在 PC 上跑完整解析流程，输出时段与未匹配 |
| `tools/check-release-notes.py` | 校验发布说明与 CHANGELOG 一致 |

### 三条踩过的坑

**① 取词粒度决定成败。** PDFBox 按**行**输出，一行横跨两列时只能整体归到一列，
会把邻居的课名、教师一起拖走。改成按**词**输出（`PdfTextExtractor`，词间距 = 0.35×字号）
后，同一份 PDF 从 7 条变成 18 条。这是结构性差异，调参调不出来。

**② 新字段"加了没接上"是最贵的错误。** `groupByCourseCode` 先加到 `PdfTableParams`，
但真正读 JSON 的是 `SchoolRules.PdfImportRules`，且 `PdfImporter` 构造时也没传 —— 
连发两版都是空转。新增规则字段的检查清单：

```
① SchoolRules 里 JSON 解析 + 字段声明
② PdfImporter 构造 PdfTableParams 时传参
③ 路由日志里打印该字段（否则无法确认生效）
④ 资源包里写值，CI 全绿后装机核对日志
```

**③ 规则类改动优先，但字段拆分往往只能改代码。** 正则里的 `(?<teacher>[^\d]*)`
会把整段吞进 teacher，规则层无法表达"在哪里断开"。判断顺序：
正则能表达 → 改包；涉及顺序/组合/切分逻辑 → 改代码。

### 发包前的三个硬性检查

| 检查 | 症状 |
|---|---|
| `docs/releases/<tag>.md` 必须存在 | 缺失则 CI `test -f` 直接 exit 1 |
| 发布说明**不得**包含"版本号提升至…"一行 | 与 CHANGELOG 比对必然不一致 |
| 标签与 `versionName` 一致 | 否则报"标签与代码版本不匹配" |

### 规则外置的边界

参数与正则可以外置（阈值、`cellRegex`、路径），**处理顺序不能**。
外置之后编译期检查消失，必须先有包内自检（见 PENDING），否则等于把错误直接推给用户。

### 验证自检是否还活着

改规则之前先确认自检没瞎：把 `selftest.json` 的 `expectSlots` 临时改成一个错的值（如 18 → 40），发包后
日志应出现 `[SelfTest] 自检 失败：… 期望≥40 实得18`，面板同时变红。**确认完立刻改回**。

为什么用这个办法而不是故意写坏 `cellRegex`：改期望值**只影响自检结论**，真实导入不受影响，
几小时后再看也不会让谁的课表变错；改坏正则则会在窗口期内影响所有导入该校课表的人。

2026-11-23 实测记录（`202611231730`）：

```
17:29:35  [Pack] 已应用 v202611231730（19 个文件）
17:29:48  [SelfTest] 自检 失败：scmzu 期望≥40 实得18
```

接着 `202611231735` 恢复为 18，日志回到 `自检 通过：scmzu 期望≥18 实得18`。

## 新学校准入

1. 必须带脱敏夹具 `pack-src/fixtures/<id>.tsv` 与 `pack-src/schools/<id>/selftest.json`；
   调试面板自检通过（条数、必含、必不含）才算接入完成。
2. 规则里**优先只写 `layout`**（四段声明）+ `cellRegex`，不再新增互斥布尔。
   旧字段只为兼容存量，新学校别用。
3. 新增学校声明的 `domains` 必须是 `edu.cn` 子域且 https —— 包被改也引不到别处。

**自检不过不要靠改夹具过关**：夹具是真实版面，改它等于把问题藏起来。

## 静态检查（0.40.4 起）

```bash
./gradlew :app:lintPreview        # 带 baseline，存量不报，只拦新增
```

`app/lint-baseline.xml` 是冻结的存量清单（87 条，多为 `UseKtx` / `AutoboxingStateCreation`）。
**新增告警会让构建失败**，要么修掉，要么显式接受后再重新生成 baseline：

```bash
rm app/lint-baseline.xml && ./gradlew :app:lintPreview   # 第一次会失败，因为它生成了新 baseline
./gradlew :app:lintPreview                              # 第二次通过
```

重新生成前先看清 diff —— 把基线当"消音器"用，等于把这一层关掉。
