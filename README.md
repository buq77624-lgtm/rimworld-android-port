# RimeGua（Port17 定制分支，`buq77624-lgtm/rimworld-android-port`）

**中文** · [English](#english)

> 非官方玩家项目，基于上游开源项目 [samilry/rimworld-android-port](https://github.com/samilry/rimworld-android-port)（MIT）Fork 并二次开发，与 Ludeon Studios 无关，也未经其认可。本仓库不含 RimWorld 的任何代码、素材或二进制文件，给玩家用的安卓安装包里也没有；运行需要玩家自己拥有的正版游戏。见文末[免责声明](#免责声明)。
>
> 应用显示名为 **RimeGua**；包名仍为 `com.local.waylith.port.custom`，数据目录与偏好键保持 `port17*`，因此可以直接覆盖更新、保留存档与设置。

## 本定制分支新增特性（v0.7.8.36 · RimWorld 1.7.5041）

- 首页殖民地插画随三套主题和深浅模式切换，恢复原主题卡片。游戏内复用监控文字和显示模式列表，减少设置页重复读盘。无需更改模组排序。
- 在「我的首页 → 布局」调整启动卡、性能档位、概览、启动工具、翻译与资源、工坊与诊断、外观与动画和主题横幅。拖动模块顶部手柄可实时重排，点完成保存。宽屏可选整行或自动并排。底栏沿用 0.7.8.30 的样式和顺序。
- 默认、双子星、夏莱继续使用原有的明暗配色。首页分层和拖动交互参考 [FlClash](https://github.com/concord-net/FlClash/tree/main/lib/views/dashboard)，使用 Android 原生视图实现。
- 存档备份进入后台任务中心。同一存档可连续备份，复制完成后才生成可见的存档文件。
- 适配目标为 1.7.5041。旧窗口接口构建说明及测试范围见 [启动器验证记录](docs/launcher-07831.md)。

在上游 Port17 核心移植的基础上，本分支重点扩展了**桌面级启动器工作台、模组生态管理、视觉与布局调控、显存/引擎调优**：

- **首页运行策略（极速 / 均衡 / 省内存）（`LauncherBackend`）**：
  - **均衡（`balanced`）**：开启分层热点优化（`TieredPGO=1`、`QuickJitForLoops=1`）；16G+ 骁龙机型保持 `GCConserveMemory=0`、托管堆不设硬顶与 10 分钟冷贴图卸载，兼顾大袭击流畅度；≤12G 机型自动启用堆硬顶与 `GC=5/7` 防爆保护。
  - **省内存（`lowmem`）**：关闭 `TieredPGO` 减少剖析与编译缓存占用，将 `GCConserveMemory` 提高到 `7`（≤6.5GB 设备为 `9`）、收紧托管堆硬上限与 Gen0 阈值（`32MB` / `24MB`），并将冷贴图卸载缩至 `4` 分钟、临时池缩至 `16`，专治 8–12G 设备高负载强杀（极速档关闭 `TieredPGO` 加快进菜单）。
- **多套启动器主题、蚀刻壁纸与监控增强（v0.7.8.18–v0.7.8.20）**：支持**默认极简 / 双子星 / 夏莱（BA）**三套主题与 4 套蚀刻壁纸切换（阿罗娜浅色 / 普拉娜暗色 + 蚀刻线稿头像）；顶部悬浮窗升级为**实时内存% + 显存% 负载预警**（`16G+` 保持 `4096 MB` 显存上限），进游戏后自动精简 `:launcher` 后台内存并补齐电池白名单与系统 `onTrimMemory` 急救机制。

- **现代桌面级安卓启动器（`LauncherActivity` / `LauncherBackend`）**：支持独立共存包名（`com.local.waylith.port.custom`）、多版本游戏归档与一键切换、存档管理、材质包/贴图批量优化、日志与崩溃诊断导出、后台任务中心及首启引导动画。
- **双栏交互式模组工作台**：
  - 集成参考 [ToumanLin/RimArcho](https://github.com/ToumanLin/RimArcho) 的依赖拓扑约束与智能排序引擎（`RimArchoOrderEngine` / `RimArchoRules`）、排序方案快照与一键回滚。
  - 支持拖拽排序、拾取放置、**多选批量启用/停用、一键启用全部、类 PC Shift 区间连选与边缘自动滚动滑扫多选**（`DragReorderListView`）。
  - 自动检测全部官方 DLC（皇权/文化/生物科技/异象/奥德赛），首次导入自动初始化 `ModsConfig.xml`；模组索引缓存带 `game/Data` + `game/Mods` 目录指纹校验，增删或导入模组后自动刷新。
- **独立隔离进程服务（含天玑 / Mali 专项适配）**：
  - `:modprep` 离线模组预编译服务（`ModPrepService` + `setup/ModPrepRunner.cs`）：进游戏前提前完成 PC Mod 预编译；天玑机型首启即自动启用安全模式（`1.5 GB` 堆 + `GC7 / 24M` + 禁 W^X）与 `PARTIAL_WAKE_LOCK` 防息屏强杀，按 4 模组 / 8 MB DLL 高频释放 Cecil 内存并自动跳过 1.6 Mono 专用 `Prepatcher`，中断可断点续编。
  - `:workshop` 独立无头创意工坊服务（`WorkshopService` + `workshop/HeadlessHost.cs`）：无需启动游戏即可登录 Steam 浏览、订阅、下载并安装创意工坊 Mod（天玑自动安全模式 + 防息屏锁）。
  - `:aitranslate` 模组 AI 汉化辅助服务（`AiTranslateService`）。
  - **离线贴图安全瘦身 & Mali ASTC 管线适配**：2K/4K 超大 PNG 自动启用 `inSampleSize=2` 低峰值内存缩放（4×4 对齐、同步缩放遮罩）、压缩/还原后自动同步清理 Mali 专属 `TextureCache/astc1` 防挤爆 ASTC 配额退回 4 倍 RGBA；护栏同步限制 `astcThreads ≤ 2`、禁用 `astcQuality=98`、禁 `astcCacheMB < 2G` 及禁强制 `gpuTextureBuild=1`。
- **高级引擎调优与实时监控（实装到引擎层）**：
  - CoreCLR JIT/GC/TieredPGO、多核 JIT（`startup.mcj`）、CPU 亲和与 ADPF 调度提示、帧率策略、ASTC 压缩、冷贴图卸载、内存裁剪等全部参数均直通 `runtime.env` / `mobile.txt` / `vram.txt`，并输出启动后实效自检报告（`logs/engine_audit.txt`）。
  - **Vulkan 显存预算调控与天玑 / ARM Mali 全链路防护（`mobile/VramBudget.cs` + `host/vulkan/vulkan_interpose.c` + `host/host.c` + `mobile/Sched.cs` + `LauncherBackend`）**：支持自定义显存预算档位或解除 4096 MB 限制（附风险提示）；提供 6 重硬件信号探测（含首次进游戏前无头 EGL GPU 探测与 Mali 驱动库探测，区分老款 Mali-G57/G68/G77 与全大核天玑）、**天玑防误触安全护栏**（自动校准并锁定 12 项高危开关，启动器与游戏内同步防护，支持开发者红字二次确认解锁）、Vulkan `VkDestroyDescriptorPool` 锁修复与 Swapchain 锁+FIFO/INHERIT 回退、CoreCLR 39 位虚拟地址默认免 W^X 保护与 ASTC 解码峰值 GC 内存护航，并在模组诊断中对 1.6 Mono 专用 `Prepatcher` 标红提示。
  - **统一芯片模式：骁龙 / 天玑一键切换 + 防误触保护（`LauncherBackend` / `LauncherActivity` / `mobile/Sched.cs` / `Setup`）**：启动器「引擎调优 → 芯片模式」与首启引导均可切换；按机型自动推荐并给出本机芯片标签。**天玑模式**锁定 ASTC 4×4、Vulkan 命令全屏障、禁 W^X、关管线缓存等 12 项防崩项；**骁龙模式**保留原生 BC7 与管线缓存，并新增 8G 以下省内存护栏（`GCConserveMemory ≥ 7`、`GCgen0size ≤ 32M`、显存预算 ≤ 3G、冷贴图 5 分钟、临时池/裁剪 Swap 上限收紧）。被锁定的开关在分段控件上显示 RimWorld 风格红色护栏图标，点击可跳转解锁（开发者红字二次确认）；`port17_ui.txt` 记录 `chip_mode` / `chip_guard_unlocked`，启动器与游戏内 `mobile/Sched.cs` 读取同一份状态。引擎默认 GC 也改为按内存分档（`host/host.c`：天玑 ≤10.5G→7 / ≤18G→5 / 其余 0；骁龙 ≤8.5G→7 / 其余 0），并可用 `runtime.env` 覆盖。芯片识别新增 `/vendor/lib64/hw/*/vulkan.mali.so`、`vulkan.mtk.so` 兜底探测，避免只靠属性漏判。
  - **新版 8 步首启引导（`GuideSpotlightOverlay` / `LauncherActivity`）**：逐页高亮芯片模式、启动与性能档位、底栏导航与左右滑动、本体与版本、智能排序与 RML、独立工坊、AI 汉化与红字排错、顶部快捷栏；引导内可直接切换芯片模式，完成后可在「使用引导」随时重看。
  - **独立内存悬浮窗 & 界面 TPS/FPS 开关（`mobile/Counters.cs`）**：游戏内「设置 → 界面」与启动器高级设置独立控制右下角 TPS/FPS 与顶部居中内存悬浮窗（`RSS | VRAM`，自适应 `Prefs.UIScale` 缩放、不挡触控）；开启开发者模式时自动避让顶部 DevMode 工具栏（移至右上，极窄屏下移到第二行），并避开刘海/挖孔区域。
- **Steam 加速变成单个开关（`LauncherActivity` / `LauncherBackend` / `workshop/Session.cs`）**：工坊页与「连接优化」对话框顶部只有一个「Steam 加速：已启用 / 已关闭」按钮。启用时按下面的协议（WS-443 优先）、区域节点、并发与代理策略连接；**关闭时是真正的直连**：`netMode=off`，服务改用 Steam 自己的服务器列表和 TCP 协议，不再并行竞速 12 个 WS-443 节点、不读缓存的最优 CM、不做 CDN 镜像测速排序、不走代理，后台服务按直连重连（`ws_accel` 偏好，默认关闭）。
- **默认界面回到原版 Port17（`mobile/KeyWheel.cs` / `mobile/Fit.cs`）**：默认使用**二级圆盘按键盘**（原版按键 UI）与 **100% 界面缩放**，不再是定制分支的「一级直出 + 185%」。已显式保存过 `uiScale` / `keyWheelMode` 的安装保持原值；没有保存过这两项的安装会跟随新默认（所以升级后界面可能变回 100%，可在 选项 → 界面 或启动器里改回）。
- **目录管理**：文件浏览页保留「系统打开」；不再内置“外部文件管理器打开”入口。
- **启动器扫描（`host/java/.../LauncherScan.java` / `ApkProvider.java` / `LauncherActivity.java`）**：启动器 **「版本与存档」** 页底部新增卡片 **「其它启动器版本」**：扫描手机上其它版本的启动器并支持启动或安装。本机已安装版本单独置顶并带金色「本机」标签。
  - **已安装的**：通过 `<queries>`（家族包名与桌面应用）获取包列表，跳过纯系统应用后直接检查 `nativeLibraryDir/libporthost.so` 或安装包 ZIP 内 `lib/*/libporthost.so`（不再受应用名称限制，改名克隆副本也可识别）；每行「启动」（`getLaunchIntentForPackage`，失败时按 `LauncherActivity` 组件直启）。
  - **目录里的安装包**：默认扫描启动器外部目录；「添加目录…」用系统 SAF 选择器持久化添加任意文件夹（存在偏好 `launcher_scan_folders`），递归（深度 6、最多 40 个 APK）扫描 `*.apk`；SAF 文档优先经 seekable FD 读取 ZIP EOCD + Central Directory 快速判定是否包含 `libporthost.so`，避免把无关大 APK 整包流式读完（不可 seek 时再回退流式检测）。
  - **去重、安装与兼容性**：重叠目录的结果按已安装/路径/签名去重并确定性排序（本机 → 其它已安装 → 安装包按 `versionCode` 降序）；同时保留同包名 APK 安装包（标注 `安装包 · 同包名`）并修正扫描数量提示与状态判断；点击「安装」时在后台线程统一原子暂存到缓存并经 `ApkProvider`（已实现 `query()` 返回 `_display_name` / `_size` / `mime_type` 与 `.apk` 校验）递交系统安装器，兼容 ColorOS / MIUI，未授予「安装未知应用」权限时自动提示并引导跳转授权页。
  - 局限：没有桌面图标的副本来不及经 `<queries>` 列出；安装新副本需与已装同包名副本签名一致，否则系统会要求先卸载。
- **AI 汉化译文精修 / 术语（`LauncherActivity` / `LauncherBackend`）**：精修页的 AI 文件计数改为只扫 `Languages/`（不再在排序里递归整个模组），跨模组检索不再解析全部 `Defs`（只有选定单模组才解析），并显示「正在扫描 x/y 模组」进度与**横向进度条**；扫描改用独立线程，异常时显示原因并可重试，不再卡在「正在检索」；仅 AI 结果为空时自动回退到「含内置中文」；检索支持空格分隔的多个关键词（匹配 Key / 中文 / 英文 / 作用域 / 模组名），结果列表可分页继续加载；「选择要查看的模组」改为**可输入关键词即时筛选**的列表，每行显示 packageId 与该模组的 AI 文件数。
- **屏幕摇杆与鼠标按键（`mobile/Sticks.cs` / `mobile/Touch.cs` / `mobile/HudEditor.cs`）**：参考 [udarmolota/RimDroid](https://github.com/udarmolota/RimDroid) 的屏幕控件做的浮动控件，默认关闭。**界面与按键调控中心 → 3. 摇杆**：四个控件各一个按钮（点一下开关并选中它，亮灯为开），下面的滑条只调**选中的**那一个（左右 / 上下 / 大小），「通用」里是不透明度、摇杆头、鼠标大小、鼠标灵敏度、视角速度和「鼠标加速与平滑」；打开该页时**拖控件中间移动、拖边缘改大小**（`mobile.txt stickView / stickMouse / stickClickL / stickClickR` 等）。调控中心顶栏只显示属于当前页的按钮（分区框属于前两页，吸附和拖动/试按属于虚拟按键页）。
  - **视角摇杆**：推杆移动镜头（地图与世界地图都可用），过 30% 死区后按推杆幅度匀速移动；环上四个箭头表示方向。
  - **鼠标摇杆**：相对移动游戏原版鼠标（`UI/Cursors/CursorCustom` 原样绘制，指哪点哪），轻点摇杆 = 在鼠标处左键；摇杆头上画着鼠标箭头。手指是一步一步的，鼠标不是：推得越快走得越远，指针平滑地跟过去（可关）。
  - **左键 / 右键**：按住即在鼠标处按下对应按键；按钮上是一只鼠标，左键或右键那一半是实心的（不再用文字）。
  - **外观**：底座（柔和阴影 + 玻璃面 + 亮边）、摇杆能走的那一圈、摇杆头（影子、实体、亮边、高光）。摇杆头默认占底座半径的一半，可在「摇杆头」里调（`stickKnob`），不再像 RimDroid 的鼠标摇杆那样几乎填满整个圆。
  - 摇杆的手指在 `Touch.Apply` 里先于触屏手势被取走，其余手指照常点、拖地图、双指缩放；开启鼠标摇杆或左右键时默认切到原版鼠标处理（提示框跟随鼠标、点击直接放置），关掉后回到原来的操作方式。
  - **绘制与命中**（`mobile/Sticks.cs` → `AfterWindows`）：引擎执行完窗口绘制回调后，直接在屏幕上画摇杆和左右键，最后画鼠标指针。不创建额外窗口，指针图形不拦截点击。摇杆和左右键按固定大小避开挖孔，绘制和触摸共用显示圆心，避让不会改写已保存的位置。原版指针贴图找不到时，使用同热点的备用箭头。
  - **给界面让位**：摇杆和左右键被游戏的窗口盖住时仍然画着（变淡），但不接手指挥（正在按住的会松开），不会挡住窗口里的按钮或吞掉点向它们的触摸。打开调控中心时抽屉若压住摇杆会自动换到没被压住的一侧。
  - **与虚拟按键的适配**：指针大小跟随界面缩放，可在调控中心里再调（`stickPointerSize`）；摇杆和左右键与虚拟按键、HUD 分区、彼此之间的重叠会计入调控中心的重叠统计并在第 3 页用红框标出；摇杆和左右键与按键一样会避开摄像头挖孔；指针控件开启期间，触屏用的屏幕「左键 / 右键」按钮不再显示（`InputMode.VirtualMouse`，不改玩家的「操作方式」设置）。
  - **进游戏与读档的耗时**：`mobile/LoadTiming.cs` 把「新建游戏 / 读档」实际用了多少秒、以及进入游戏的时刻写进日志，变慢时有数字可看。
- **游戏内 HUD 布局与虚拟按键调控中心（`mobile/HudEditor.cs` / `HudScale.cs` / `KeyWheel.cs`）**：支持分区独立 HUD 缩放与可视化拖拽编辑虚拟按键栏。
- **RimWorld 1.7.5036 适配与性能优化（v0.7.8.15–v0.7.8.17）**：`PortMobile.dll` 在 `1.7.5036`、`1.7.5028` 与 `1.7.5014` 上通过引用/成员校验；`Sticks.cs` 合并为单图集绘制并优化热路径（空窗早退、指针微距吸附、减少多余矩阵复位及材质标志固定）；`Touch.cs` 热路径改用索引循环、`FrameRate.cs` 增加 `TickManagerUpdate` 补丁自检与外部 Mod 冲突感知、`MemTrim.cs` 在高 Swap 场景改用轻量 Gen-1 回收；`Fit.cs`（`GizmoFit`）消除命令栏排版 $O(N^2)$ 与重复虚调用；`host/glfw/glfw_android.c` 重编 `libglfw.so`（同步同帧触摸/指针合并、`ANativeWindow` 引用计数护栏及帧率投票去重与重建自动重投）；`LauncherActivity.java` 冷启动首屏去重渲染并后台化硬件配置落盘。

> 想基于本分支继续修改、定制界面或新增引擎参数？请阅读 **[二次开发与自定义修改指南（docs/CUSTOMIZING.md）](docs/CUSTOMIZING.md)**。

## 借鉴与致谢项目（Inspirations & Acknowledgments）

本定制分支在功能设计、算法规则与交互体验上深度借鉴并致敬以下优秀 RimWorld 开源社区项目：

| 项目 | 仓库 / 地址 | 借鉴与参考内容 |
|---|---|---|
| **Port17（上游核心）** | [samilry/rimworld-android-port](https://github.com/samilry/rimworld-android-port) | MIT 开源上游核心移植：.NET 10 CoreCLR、Waylith / Vulkan / GLFW / 音频原生层、`PortHooks` / `PortMobile` / `PortSetup` / `PortWorkshop` 基础架构 |
| **RimArcho** | [ToumanLin/RimArcho](https://github.com/ToumanLin/RimArcho) | 模组智能排序算法、强/弱拓扑约束分级与日志语料约束权重表（`observed.json`）、多版本管理及红字排错思路（见 `RimArchoOrderEngine.java` / `RimArchoRules.java`） |
| **RimCrow** | [Inky-Feather/RimCrow](https://github.com/Inky-Feather/RimCrow) | 双栏交互式模组工作台布局、模组缩略图缓存、依赖与异常高亮、拖拽排序、多方案/快照备份、贴图优化与日志分组诊断等桌面端模组管理器交互设计 |
| **AI 智能汉化网络（ATC）** | [as5611198/RimWorld-Auto-AI-Translation-Core](https://github.com/as5611198/RimWorld-Auto-AI-Translation-Core) · [Steam 工坊](https://steamcommunity.com/sharedfiles/filedetails/?id=3721659501) | 多 AI 供应商 / OpenAI 兼容接口接入、自动扫描 `Keyed` / `DefInjected` / `Defs` 未汉化词条、占位符与 XML 标签安全校验及边玩边译体验（见 `AiTranslateService.java`） |
| **RimSort & 社区排序规则库** | [RimSort/RimSort](https://github.com/RimSort/RimSort) · [RimSort/Community-Rules-Database](https://github.com/RimSort/Community-Rules-Database) | 社区模组排序规则库（`communityRules.json`）、`loadTop` / `loadBottom` 层级规范及模组排序规则生态 |

---

## 上游项目简介（samilry/rimworld-android-port）

Port17 让 RimWorld 1.7 在安卓手机上运行，电脑版的 mod 不用改就能用。1.7 把游戏从 Unity 搬到了 Ludeon 自研的 Waylith 引擎：一个 .NET 10 程序，用 Vulkan 渲染。电脑版跑在 Ludeon 修改过的 .NET 运行时上，手机上用的是微软发布的标准 .NET 10 CoreCLR for Android。本项目补上两者之间的差距：安卓宿主、平台层、引擎原生库的安卓版、运行时兼容开关的模拟、mod 在手机上的现场准备，以及一层为手指设计的触控和界面适配。

详细技术文档：[docs/TECHNICAL.md](docs/TECHNICAL.md)（中文）· 英文概要：[docs/OVERVIEW.en.md](docs/OVERVIEW.en.md) · 更新日志：[CHANGELOG.md](CHANGELOG.md)

## 开发者

- **samilry**：项目负责人。定目标、做决定、在真实手机上测试、发布。
- **Claude（Anthropic）**，通过 Claude Code 工作：承担了大部分工程工作，包括分析、设计、实现、测试工具和这份文档。

## 亮点（实测数字）

- **电脑版 mod 原样可用**：mod 文件一个字节都不改，手机在 mod 第一次加载前自动准备一份副本（ModPrep，规则第 14 版）。负责人自己用 130 多个 mod 的列表在手机上游玩；34 个热门界面 mod 的自动冒烟测试没有发现移植层报错。
- **在标准运行时上模拟 Ludeon 的运行时分支**：游戏配置里开着 20 个 `WaylithClr.*` 兼容开关（1.7.4995 又加了字段注入两项）。手机上照电脑运行时的实际行为，分别用 CoreLib 补丁、`libcoreclr.so` 的两处二进制补丁、mod 准备规则、Harmony 发射修补和防内联重建来模拟（只有一项没找到可测的差别，未模拟）。
- **1.7 + CoreCLR 对比早先的 1.6 移植版（Unity + IL2CPP）**：同一个原版百人存档、三倍速、帧率上限 60，31–36 FPS / 339–353 TPS → 57 FPS / 359 TPS；每个 tick 的主线程周期减半，界面每帧的周期少四分之三。
- **内存**：原版百人场景（进程 PSS + 显存）约 5.4 GB → 2.3 GB；106 个 mod 的场景约 7.4 GB → 4.4 GB。
- **着色器与电脑一致**：把电脑版用的 Slang 2026.19 编进安卓；372 个着色器的语料里，电脑能编的 371 个在手机上输出逐字节相同的 SPIR-V。
- **Mali GPU**：不能采样 BC 压缩贴图，先解码兜底，再在手机上转成 ASTC 4×4 并缓存（图集 821 MB，解成 RGBA 要约 3.3 GB）。
- **安装包不含游戏**：测试者安装包约 55 MB；玩家导入自己的游戏后在手机上现场处理，开发机上从选中游戏压缩包到主菜单 44 秒。
- **游戏内的创意工坊下载器**：用玩家自己的 Steam 登录，一个 146 个 mod 的合集（2.5 GB）约 17 分钟下载安装完，零失败。
- **三周多、476 次提交**（2026-10-13 至 11-06），期间跟进了 8 次游戏更新（1.7.4976 → 4998）。本仓库的历史里是其中 300 多次，其余 140 多次只改了不公开的开发记录和测试指南。每天改了什么见[更新日志](CHANGELOG.md)。

## 架构

```mermaid
flowchart TB
    subgraph APK["APK（不含游戏文件）"]
        JAVA["Java：MainActivity（NativeActivity）<br/>输入法视图 · 导入/处理/游戏前台服务<br/>崩溃报告 · 文件提供者"]
        HOST["libporthost.so：host.c<br/>启动 .NET 10 CoreCLR"]
        CLR[".NET 10 CoreCLR（android-arm64）<br/>补过的 CoreLib · libcoreclr 两处补丁"]
        NATIVE["原生库<br/>GLFW 垫片 · Vulkan 拦截层 · waylithaudio（miniaudio）<br/>Slang 2026.19 · VMA · ImGui/FreeType · KTX · astcenc"]
    end
    subgraph PORT["移植层（托管）"]
        HOOKS["PortHooks.dll：启动钩子<br/>程序集解析 · ModPrep · HarmonyCompat · 贴图"]
        MOBILE["PortMobile.dll：主菜单时加载<br/>触控 · 界面适配 · 按键盘 · 运行记录 · 测试代理"]
        WS["PortWorkshop.dll<br/>创意工坊下载器"]
        SETUP["PortSetup.dll<br/>处理玩家导入的游戏"]
    end
    subgraph GAME["玩家自己的游戏（导入）"]
        ASM["RimWorld 1.7 程序集<br/>（平台检查已改写）"]
        ENGINE["Waylith 引擎（Waylith.dll 与 Brutal 封装库）"]
        MODS["电脑版 mod<br/>（手机上另存准备好的副本）"]
    end
    JAVA --> HOST --> CLR --> HOOKS --> ASM
    ASM --> ENGINE --> NATIVE
    ASM -->|主菜单| MOBILE --> WS
    HOOKS -->|准备| MODS
    SETUP -->|改写| ASM
    MOBILE -.->|Harmony 补丁| ENGINE
```

## 仓库结构

| 文件夹 | 内容 |
|---|---|
| `hooks/` | PortHooks.dll，CoreCLR 的启动钩子，在游戏 `Main` 之前运行：Unity 程序集名的解析、mod 准备的入口、Harmony 发射前的栈修补、贴图（BC 解码、ASTC）、显存预算、字体、缺失程序集替身、启动监视 |
| `mobile/` | PortMobile.dll，手机层，主菜单出现时加载：触控手势、点按辅助、列表滑动、窗口适配、按键盘与鼠标键、挖孔避让、帧率与调度、内存整理、运行记录、测试代理、mod 导入与排序 |
| `workshop/` | PortWorkshop.dll，游戏内的 Steam 创意工坊下载器（基于 SteamKit2），在单独的加载上下文里运行 |
| `patch/` | patch.dll，电脑端的 Cecil 改写器（平台检查、Harmony 的 bionic 适配、CoreLib 补丁、类型转发程序集、引用检查）；`ModPrep.cs` 是 mod 准备规则，和 PortHooks 共用一份源码 |
| `setup/` | PortSetup.dll，在手机上处理玩家导入的游戏副本（单独进程） |
| `host/` | 安卓宿主：`host.c`、Java 层、GLFW 垫片、Vulkan 拦截层、桩库；构建和推送脚本；MCP 驱动和测量脚本；第三方许可（`host/licenses/`） |
| `native/` | 引擎原生库的安卓构建：waylithaudio（miniaudio）、Slang 构建脚本和补丁、ImGui 扁平 C 接口生成器和补丁、VMA、KTX、astcenc、MonoMod 在 bionic 上的辅助库 |

## 玩家怎么用

1. 拥有 RimWorld 正版（Steam）。移植需要 1.7（写这份文档时它是 Steam 上的 "unstable" 测试分支）；1.6 的游戏文件夹导入不了。
2. 把自己电脑上的游戏文件夹（或打成的 zip）拷到手机上。
3. 安装测试者安装包。第一次启动时选中这个 zip 或文件夹：应用把它复制进自己的目录，在手机上处理（开发机上约 8 秒），然后进入主菜单。自己拥有的 DLC 一起导入。
4. mod：在 Mod 页用“导入Mod…”导入电脑上的 mod 文件夹或 zip，或者在游戏内的创意工坊窗口用自己的 Steam 账号下载。

要求：64 位 ARM（arm64-v8a）、Android 8.0 及以上、支持 Vulkan 的 GPU（Adreno、Mali 都可以）、导入时约 3 GB 空闲空间。

## 从源码构建

完整步骤见 [BUILDING.md](BUILDING.md)。在 Windows 的 Git Bash 里：

1. `host/fetch-deps.sh` 按构建用的版本从官方来源下载并校验全部依赖：Android NDK r23b（Slang 用 r27c）、SDK build-tools 34 和 platform android-34、Temurin JDK 11、.NET 10.0.12 的安卓运行时包和 crossgen2、Roslyn、Mono.Cecil、ILSpy 命令行、工坊下载器的 NuGet 库、各原生库的上游源码和 Slang 2026.19。
2. `host/build-all.sh` 依次编 patch.dll、PortHooks、准备 `build/game`、PortMobile、PortWorkshop、PortSetup、CoreLib、原生库，最后打出 `build/port17-tester.apk`（不含游戏文件）。

另需自己的 RimWorld 1.7、创意工坊里 Harmony mod 的 `0Harmony.dll`，以及 Git for Windows、Node.js、.NET 8 运行时，编 Slang 用的 Visual Studio 2022 和 Python 3。用同一版本的游戏，构建出的程序集和原生库与开发机上的逐字节相同（Slang 的库例外：它们记着自己构建目录的路径）。开发时也可以用 `host/build.sh` 打宿主 APK，再用 `host/stage.sh` 经 adb 把运行时和自己的游戏推到自己的手机上。

## 第三方组件与许可

| 组件 | 版本 | 许可 | 用途 |
|---|---|---|---|
| .NET 运行时（android-arm64）、System.IO.Hashing、BinaryFormatter 兼容包 | 10.0.12 / 10.0.0 | MIT | CoreCLR 与类库；CoreLib 按 Ludeon 的开关补过并重新预编译 |
| Harmony（Harmony mod 的 1.7 版 0Harmony.dll），内含 MonoMod、Iced | 3.0 | MIT | mod 的补丁框架；移植改写了它的少数调用 |
| Mono.Cecil | 0.11.6 | MIT | 程序集改写（电脑和手机上） |
| SteamKit2 | 3.4.0 | LGPL-2.1（未修改、单独的 DLL，可替换） | 创意工坊下载器 |
| protobuf-net / QRCoder / ZstdSharp（含 zstd） | 3.2.56 / 1.8.1 / 0.8.7 | Apache-2.0 / MIT / MIT（zstd：BSD） | 创意工坊下载器 |
| Vulkan Memory Allocator、Vulkan-Headers | 3.3.0 / 1.3.296 | MIT / Apache-2.0 或 MIT | libvma.so、Vulkan 拦截层 |
| Dear ImGui（docking）、FreeType | 1.92.2 / 2.13.3 | MIT / FreeType License | 引擎的界面库 |
| gli、glm | — | Happy Bunny 或 MIT | libgli.so |
| Slang（含 glslang、SPIRV-Tools、SPIRV-Headers、cmark-gfm、mimalloc、miniz、lz4、unordered_dense、fast_float） | 2026.19 | Apache-2.0 with LLVM Exception（各子组件按自己的许可） | 着色器编译器 |
| KTX-Software（libktx，只读部分） | 4.4.0 | Apache-2.0 | libKtx.so |
| miniaudio、stb（image、image_write、vorbis） | 0.11.22 / — | Unlicense 或 MIT-0；MIT 或公有领域 | 音频库、图片读写 |
| Arm ASTC Encoder | 5.7.0 | Apache-2.0 | Mali 上的 ASTC 编码 |
| Noto Emoji | 3.002 | SIL OFL 1.1 | 表情字形后备字体 |
| android_native_app_glue；LLVM libc++ / libunwind | — | Apache-2.0；Apache-2.0 with LLVM Exception | 宿主；NDK 链接进的运行库 |

许可原文和说明在 [`host/licenses/`](host/licenses/)（总说明 [`NOTICE.txt`](host/licenses/NOTICE.txt)），每个安装包都带着一份。Mod 页的自动排序用到 RimSort 社区排序规则库；本仓库不包含这份数据，构建时由 `host/modrules/build.js` 下载并转换成 `ModRules.txt`。

## 许可证

本项目自己的代码采用 MIT 许可（LICENSE 文件随后加入）。第三方组件按各自的许可。

## 免责声明

- 本项目是非官方的玩家自制项目，与 Ludeon Studios 没有关系，也没有得到 Ludeon Studios 的认可或支持。
- RimWorld 是 Ludeon Studios 的商标。
- 本仓库不含 RimWorld 的任何游戏代码、素材或二进制文件，给玩家用的安装包里也没有。玩家需要自己拥有正版游戏（以及想用的 DLC），并自己导入。
- RimWorld 用户协议要求 mod 附带的声明见 `host/licenses/NOTICE.txt`，应用的导入对话框里也会显示。
- mod 归各自的作者所有，本项目不分发 mod。

---

## English

**Port17 Custom Fork (`buq77624-lgtm/rimworld-android-port`)**

> An unofficial fan fork of [samilry/rimworld-android-port](https://github.com/samilry/rimworld-android-port) (MIT), not affiliated with or endorsed by Ludeon Studios. This repository contains no RimWorld code, assets or binaries, and neither does the APK made for players; you need your own copy of the game. See the [disclaimer](#disclaimer).

### Custom Fork Additions & Inspirations (v0.7.8.36 · RimWorld 1.7.5041)

The home editor supports reordering, hiding and resizing sections, separate card ordering, live drag feedback and reset. The dock retains the 0.7.8.30 design and order. Existing theme palettes are unchanged. Save backups run in the task center.

Built on top of upstream Port17, this fork adds a desktop-style Android Launcher with three switchable themes (**Default Minimal**, **Twin Starlight**, and **Schale BA** featuring **Arona Light** & **Plana Dark** skewed geometry), home performance profiles (**Fast** `TieredPGO=0` for quicker menu load, **Balanced** `TieredPGO=1` + balanced GC for sustained late-game throughput, **Low Memory** `TieredPGO=0` + `GCConserveMemory=7/9` + tightened Gen0 cap to curb OOM/low-memory kills), post-launch `:launcher` memory slimming & trim refinements (`MemTrim.cs` / `ColdTextures.cs`), a dual-pane Mod Manager (multi-select, Shift-style range select, swipe-to-select, DLC auto-detection, directory-fingerprinted index cache, legacy Mono `Prepatcher` red diagnostic), offline `:modprep` (with Dimensity safe-mode `GC7/24M`, 4-mod/8 MB Cecil GC trim & WakeLock), headless `:workshop`, background `:aitranslate`, low-RAM 4×4-aligned offline Texture Optimizer (with `TextureCache/astc1` invalidation & live ASTC cache telemetry), Vulkan VRAM budget control, full MediaTek Dimensity / ARM Mali 6-signal auto-detection & safety guardrails (auto-locking risky Vulkan/ASTC/GC/CPU options in Launcher & in-game with optional developer unlock), a unified **Snapdragon / Dimensity chip mode** switch (Dimensity keeps ASTC 4×4, full Vulkan barriers, W^X off; Snapdragon keeps native BC7 pipeline caches and adds an 8 GB low-RAM guard; locked options carry a RimWorld-style red guard icon and can be released from Engine Tuning), RAM-tiered default `GCConserveMemory` in `host/host.c`, a new 8-step first-run spotlight guide, a single **Steam acceleration on/off switch** (on follows the WS-443 / region / concurrency / proxy strategy; off connects directly and applies nothing), **upstream-aligned UI defaults** for new installs (radial key wheel at 100% interface scale), HUD Studio, an independent UIScale-aware memory overlay (`RSS | VRAM`) that steps aside for the DevMode toolbar, floating **on-screen sticks and mouse buttons** (`mobile/Sticks.cs` single-atlas rendering, pointer smoothing, DevTools/window yield, cutout avoidance, and hot-path optimizations), **RimWorld 1.7.5036** compatibility with performance optimizations (`Touch.cs`, `FrameRate.cs`, `MemTrim.cs` high-swap Gen-1 trim, `Fit.cs` `GizmoFit` array reuse, rebuilt `libglfw.so` with touch/cursor coalescing + `ANativeWindow` lifetime & frame-rate re-voting, launcher cold-start dedup, and config write-skip in `LauncherBackend`), and the **Other Launcher Versions** scanner/installer (`LauncherScan.java` / `ApkProvider.java` with seekable ZIP EOCD+CD APK probing, same-package APK support, deduplication/sorting, background staging, and `ApkProvider.query()` support).

> Want to modify or build your own fork on top of this branch? See the **[Customization & Modding Guide (docs/CUSTOMIZING.md)](docs/CUSTOMIZING.md)**.

Special thanks and inspirations from the RimWorld open-source community:

- **[samilry/rimworld-android-port](https://github.com/samilry/rimworld-android-port)** (MIT): Upstream Android CoreCLR / Waylith / Vulkan / `PortHooks` / `PortMobile` / `PortSetup` / `PortWorkshop` core port.
- **[ToumanLin/RimArcho](https://github.com/ToumanLin/RimArcho)**: Smart mod sorting, strong/weak topological constraint grading via log-corpus strength weights (`observed.json`), multi-version management, and error-log diagnostics.
- **[Inky-Feather/RimCrow](https://github.com/Inky-Feather/RimCrow)**: Dual-pane interactive mod manager UX, preview thumbnail caching, dependency/issue highlighting, drag-and-drop ordering, snapshots/profiles, texture optimization, and grouped log diagnostics.
- **[AI Translation Network / RimWorld-Auto-AI-Translation-Core](https://github.com/as5611198/RimWorld-Auto-AI-Translation-Core)** ([Steam Workshop](https://steamcommunity.com/sharedfiles/filedetails/?id=3721659501)): Multi-provider OpenAI-compatible AI translation workflow, `Keyed`/`DefInjected`/`Defs` scanning, placeholder/XML safety checks, and background translation UX.
- **[RimSort](https://github.com/RimSort/RimSort) & [Community-Rules-Database](https://github.com/RimSort/Community-Rules-Database)**: Community load-order rules (`communityRules.json`) and tier conventions.

---

**Upstream Port17 Overview**

Port17 runs RimWorld 1.7 on Android phones, with PC mods working unchanged. Version 1.7 moved the game from Unity to Ludeon's in-house Waylith engine: a .NET 10 application that renders with Vulkan. On the PC it runs on Ludeon's patched .NET runtime; on the phone it runs on Microsoft's stock .NET 10 CoreCLR for Android. The project closes the gap between the two: an Android host, a platform layer, Android builds of the engine's native libraries, emulation of the runtime's compatibility switches, on-device preparation of mods, and a touch and interface layer made for fingers.

Technical write-up: [docs/TECHNICAL.md](docs/TECHNICAL.md) (Chinese) · summary in English: [docs/OVERVIEW.en.md](docs/OVERVIEW.en.md) · changelog: [CHANGELOG.en.md](CHANGELOG.en.md)

## Developers

- **samilry**: project owner. Set the goals, made the decisions, tested on real phones, publishes the project.
- **Claude (Anthropic)**, working through Claude Code: most of the engineering, including analysis, design, implementation, the testing tools and this documentation.

## Highlights (measured)

- **PC mods work unchanged.** Mod files are never edited; the phone prepares its own copy before a mod's first assembly loads (ModPrep, rules version 14). The owner plays on the phone with a list of 130+ mods; an automated smoke test of 34 popular interface mods found no errors from the port.
- **Ludeon's runtime switches, emulated on the stock runtime.** The game's runtimeconfig turns on 20 `WaylithClr.*` compatibility switches (two more for field injection since 1.7.4995). Following what the PC's runtime actually does, the phone reproduces them with a patched CoreLib, two binary patches in `libcoreclr.so`, mod-preparation rules, repairs to Harmony's emitted code and a guard against inlining (one switch showed no measurable difference and is not emulated).
- **1.7 on CoreCLR vs. the earlier 1.6 port (Unity + IL2CPP)**, same vanilla 100-colonist save at 3× speed with a 60 FPS cap: 31–36 FPS / 339–353 TPS → 57 FPS / 359 TPS; main-thread cycles per tick halved, interface cycles per frame down by three quarters.
- **Memory**: vanilla 100-colonist scene (process PSS + GPU memory) ≈5.4 GB → 2.3 GB; a 106-mod scene ≈7.4 GB → 4.4 GB.
- **Shaders identical to the PC**: the PC's own shader compiler, Slang 2026.19, built for Android; all 371 shaders the PC compiles from a 372-shader corpus give byte-identical SPIR-V on the phone.
- **Mali GPUs** cannot sample BC textures: BC is decoded as a fallback, then re-encoded to ASTC 4×4 on the phone and cached (atlases 821 MB instead of ≈3.3 GB as RGBA).
- **No game files in the APK**: the tester APK is ≈55 MB; players import their own copy, which is prepared on the phone: 44 s from picking the game's zip to the main menu on the development phone.
- **In-game Steam Workshop downloader**: with the player's own Steam login, a 146-mod collection (2.5 GB) was downloaded and installed in about 17 minutes without a failure.
- **A little over three weeks, 476 commits** (2026-10-13 to 11-06), following 8 game updates (1.7.4976 → 4998). 300+ of them are this repository's history; the other 140+ only updated the private development log and tester guides. What changed each day is in the [changelog](CHANGELOG.en.md).

## Architecture

```mermaid
flowchart TB
    subgraph APK["APK (no game files)"]
        JAVA["Java: MainActivity (NativeActivity)<br/>IME view · import/setup/game services<br/>crash reports · files provider"]
        HOST["libporthost.so: host.c<br/>starts .NET 10 CoreCLR"]
        CLR[".NET 10 CoreCLR (android-arm64)<br/>patched CoreLib · two libcoreclr patches"]
        NATIVE["native libraries<br/>GLFW shim · Vulkan interposer · waylithaudio (miniaudio)<br/>Slang 2026.19 · VMA · ImGui/FreeType · KTX · astcenc"]
    end
    subgraph PORT["port layer (managed)"]
        HOOKS["PortHooks.dll: startup hook<br/>assembly binding · ModPrep · HarmonyCompat · textures"]
        MOBILE["PortMobile.dll: loaded at the main menu<br/>touch · UI fitting · key wheel · run record · test agent"]
        WS["PortWorkshop.dll<br/>Workshop downloader"]
        SETUP["PortSetup.dll<br/>prepares the imported game"]
    end
    subgraph GAME["the player's own game (imported)"]
        ASM["RimWorld 1.7 assemblies<br/>(platform checks rewritten)"]
        ENGINE["Waylith engine (Waylith.dll and the Brutal libraries)"]
        MODS["PC mods<br/>(prepared copy on the phone)"]
    end
    JAVA --> HOST --> CLR --> HOOKS --> ASM
    ASM --> ENGINE --> NATIVE
    ASM -->|main menu| MOBILE --> WS
    HOOKS -->|prepares| MODS
    SETUP -->|rewrites| ASM
    MOBILE -.->|Harmony patches| ENGINE
```

## Repository layout

| Folder | Contents |
|---|---|
| `hooks/` | PortHooks.dll, the CoreCLR startup hook that runs before the game's `Main`: resolving Unity assembly names, the entry to mod preparation, stack repair before Harmony emits code, textures (BC decoding, ASTC), the GPU memory budget, fonts, stand-ins for missing assemblies, a start-up watchdog |
| `mobile/` | PortMobile.dll, the phone layer, loaded when the main menu appears: touch gestures, tap assist, list swiping, window fitting, key wheel and mouse buttons, camera-cutout avoidance, frame pacing and scheduling, memory trimming, the run record, the test agent, mod import and sorting |
| `workshop/` | PortWorkshop.dll, the in-game Steam Workshop downloader (on SteamKit2), loaded into a load context of its own |
| `patch/` | patch.dll, the PC-side Cecil rewriter (platform checks, Harmony on bionic, the CoreLib patch, type-forwarding facades, reference checks); `ModPrep.cs` holds the mod-preparation rules, one source shared with PortHooks |
| `setup/` | PortSetup.dll, which prepares the player's imported game on the phone (in a process of its own) |
| `host/` | the Android host: `host.c`, the Java side, the GLFW shim, the Vulkan interposer, stub libraries; build and staging scripts; the MCP driver and measuring scripts; third-party licenses (`host/licenses/`) |
| `native/` | Android builds of the engine's native libraries: waylithaudio (miniaudio), the Slang build script and patch, the ImGui flat C API generator and patches, VMA, KTX, astcenc, MonoMod's helpers for bionic |

## How a player uses it

1. Own RimWorld on Steam. The port needs 1.7 (at the time of writing, Steam's "unstable" beta branch); a 1.6 game folder is not accepted.
2. Copy your game folder (or a zip of it) from your PC to the phone.
3. Install the tester APK. On the first start, pick that zip or folder: the app copies it into its own storage, prepares it on the phone (about 8 s on the development phone) and opens the main menu. The DLCs you own come along.
4. Mods: import PC mod folders or zips with "Import mods..." on the mod page, or download them in the in-game Workshop window with your own Steam account.

Requirements: 64-bit ARM (arm64-v8a), Android 8.0 or later, a Vulkan GPU (Adreno and Mali both work), about 3 GB of free storage for the import.

## Building from source

The full procedure is in [BUILDING.md](BUILDING.md). In Git Bash on Windows:

1. `host/fetch-deps.sh` downloads every dependency at the version the build uses, from its original publisher, and checks it: the Android NDK r23b (r27c for Slang), SDK build-tools 34 and platform android-34, the Temurin JDK 11, the .NET 10.0.12 Android runtime pack and crossgen2, Roslyn, Mono.Cecil, ILSpy's command line, the Workshop downloader's NuGet libraries, the upstream sources of the native libraries and Slang 2026.19.
2. `host/build-all.sh` builds patch.dll, PortHooks, the staged `build/game`, PortMobile, PortWorkshop, PortSetup, the CoreLib and the native libraries, and finally `build/port17-tester.apk` (no game files).

You also need your own RimWorld 1.7, the Harmony mod's `0Harmony.dll` from the Workshop, and Git for Windows, Node.js, the .NET 8 runtime, and for Slang's build Visual Studio 2022 and Python 3. With the same game version, the assemblies and native libraries come out byte for byte as on the development machine (except Slang's libraries, which record the path of their build folder). For development, `host/build.sh` makes the host APK and `host/stage.sh` pushes the runtime and your own game to your own phone over adb.

## Third-party components and licenses

The components and their licenses are listed in the table of the Chinese section above. License texts and attributions are in [`host/licenses/`](host/licenses/) (overview in [`NOTICE.txt`](host/licenses/NOTICE.txt)), and every APK carries a copy. In short: .NET runtime (MIT), Harmony with MonoMod and Iced (MIT), Mono.Cecil (MIT), SteamKit2 (LGPL-2.1, unmodified separate DLL), protobuf-net (Apache-2.0), QRCoder and ZstdSharp (MIT), VMA (MIT), Vulkan-Headers (Apache-2.0 or MIT), Dear ImGui (MIT), FreeType (FreeType License), gli/glm, Slang and its bundled libraries (Apache-2.0 with LLVM Exception and others), KTX-Software (Apache-2.0), miniaudio, stb, Arm ASTC Encoder (Apache-2.0), Noto Emoji (OFL 1.1), android_native_app_glue and LLVM libc++/libunwind. The mod page's auto-sort uses RimSort's community load-order rules; that data is not in this repository, `host/modrules/build.js` downloads and converts it into `ModRules.txt` at build time.

## License

This project's own code is under the MIT License (a LICENSE file will be added). Third-party components keep their own licenses.

## Disclaimer

- This is an unofficial fan project. It is not affiliated with, endorsed by or supported by Ludeon Studios.
- RimWorld is a trademark of Ludeon Studios.
- No game code, assets or binaries are included in this repository or in the APK made for players. Players need their own copy of the game (and of any DLC they want to use) and import it themselves.
- The notice RimWorld's EULA asks mods to carry is in `host/licenses/NOTICE.txt` and is shown in the app's import dialog.
- Mods belong to their authors; this project does not distribute mods.
