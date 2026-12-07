# Port17 定制分支二次开发与修改指南（Customizing & Modding Guide）

本指南面向希望 Fork 本仓库（`buq77624-lgtm/rimworld-android-port`）并进行二次修改、定制 UI、添加引擎参数或修改模组管理逻辑的开发者与玩家。

> **合规提醒**：本仓库不包含任何 RimWorld 游戏本体、DLC、素材或正版程序集，也不包含签名私钥（`*.keystore`）。请勿在 Fork 仓库或 PR 中提交任何游戏文件、API Key、个人签名证书或 `build/` 编译产物。

---

## 一、仓库核心模块地图

本定制分支在 `samilry/rimworld-android-port` 上游架构之上分为 **5 大层**，改什么功能只需定位到对应文件：

### 1. Android 启动器与模组工作台（Java 8，`host/java/com/local/waylith/port/`）

> **注意**：`host/build.sh` 使用 `javac -source 8 -target 8`（且部分构建环境沿用 Java 8 语法规范），修改 Java 文件时请避免 `var`、文本块等高版本语法，建议坚持使用标准 Java 8 写法（匿名内部类/显式泛型）。

| 文件 | 职责 |
|---|---|
| `LauncherActivity.java` | 启动器主界面：首页看板、双栏模组管理（多选/滑扫连选/Shift 区间连选/拖拽排序）、多版本切换、高级引擎设置、贴图优化、日志导出、关于与开源声明弹窗 |
| `LauncherBackend.java` | 启动器后端逻辑：文件路径（`game/`、`Mods/`、`ModsConfig.xml`）、`mobile.txt` / `runtime.env` / `vram.txt` 读写、DLC 实时检测、模组索引缓存与目录指纹（`computeModDirsFingerprint`）、首次 `ModsConfig.xml` 初始化、游戏/Mod 导入与备份 |
| `LauncherUi.java` | 统一设计系统：浅色/深色主题调色板（`Palette`）、圆角卡片、按钮、Apple 风格弹窗、`assets/theme/` 素材加载 |
| `DragReorderListView.java` | 模组列表控件：长按拖拽排序 + 右侧勾选轨上下滑扫连选（含 60fps 边缘自动滚动） |
| `RimArchoOrderEngine.java` / `RimArchoRules.java` | 借鉴 RimArcho 与 RimSort 的模组依赖拓扑排序引擎、社区规则下载与强/弱约束分级 |
| `LauncherTaskManager.java` | 后台任务队列与右上角悬浮进度中心 |
| `LaunchSplashOverlay.java` / `AmbientBackdropView.java` | 启动开屏动画与动态背景层 |
| `GuideSpotlightOverlay.java` / `DockIndicatorView.java` / `SwipeTabFrame.java` | 新手聚光灯引导、底部导航栏指示器、左右滑动切页容器 |
| `ModPrepService.java` / `WorkshopService.java` / `AiTranslateService.java` | 三个独立进程前台服务（`:modprep` 离线预编译、`:workshop` 无头创意工坊、`:aitranslate` 后台 AI 汉化） |
| `MainActivity.java` / `GameService.java` / `Payload.java` | 游戏宿主 `NativeActivity`、游戏保活服务、首次启动按 `assets/payload.txt` 标记自动解压 `assets/payload.zip` |

### 2. 游戏内手机适配与运行期补丁（C#，`mobile/` → `PortMobile.dll`）

| 文件 | 职责 |
|---|---|
| `Entry.cs` | 补丁总入口、`AfterUIRootOnGUI()` 顶层绘制调度、`WriteEngineAudit()` 启动实效自检报告（输出到 `logs/engine_audit.txt`） |
| `Settings.cs` | 读写 `game/mobile.txt`，支持 `Settings.Changed` 事件与 `PollExternalChanges` 运行期热更新 |
| `Counters.cs` | 两个独立开关：游戏内「选项 → 界面」的右下角 `显示 TPS 和 FPS`（`showCounters`）与顶部居中 `显示内存占用悬浮窗 (RSS / VRAM)`（`showMemOverlay`） |
| `VramBudget.cs` | 读取 `game/vram.txt`，修正安卓驱动缺少 `VK_EXT_memory_budget` 时的 VMA 堆上限与实时显存采样 |
| `HudEditor.cs` / `HudScale.cs` | 游戏内「布局与界面调控中心」与各 HUD 分区独立缩放 |
| `KeyWheel.cs` / `MouseButtons.cs` / `Touch.cs` / `TapAssist.cs` | 虚拟按键栏、虚拟鼠标键、触控手势与点按防抖 |
| `Sched.cs` / `FrameRate.cs` / `MemTrim.cs` / `ColdTextures.cs` | CPU 亲和与 ADPF 调度提示、帧率策略、加载后内存裁剪、冷贴图卸载 |

### 3. 独立 .NET 工具进程（C#，`setup/` & `workshop/`）

| 文件 | 产物 | 职责 |
|---|---|---|
| `setup/Setup.cs` | `PortSetup.dll` | 首次导入游戏时在手机上改写游戏程序集 |
| `setup/ModPrepRunner.cs` | `PortModPrep.dll` | `:modprep` 服务调用的离线 Mod 预编译执行器 |
| `workshop/HeadlessHost.cs` + `Session.cs` + `Downloads.cs` | `PortWorkshopHost.dll` | `:workshop` 服务调用的无头 Steam 创意工坊登录与下载器（需 `-define:HEADLESS_WORKSHOP`） |

### 4. Native 宿主与 Vulkan 拦截层（C，`host/`）

| 文件 | 产物 | 职责 |
|---|---|---|
| `host/host.c` | `libporthost.so` | 启动 .NET 10 CoreCLR，自动探测天玑/Mali（免 W^X、15 GB 以下保留 GC 内存保守、Setup/ModPrep/Workshop 首启安全模式），并加载 `game/runtime.env` |
| `host/vulkan/vulkan_interpose.c` | `libvulkan.so` | Vulkan 拦截层：表面变换与 Swapchain 互斥/FIFO 回退、`VkDescriptorPool` 并发释放锁、Mali 默认禁用持久化 `VkPipelineCache`、老 Mali D24 降级，以及根据 `game/vram.txt` 控制设备显存预算上限 |

---

## 二、常见修改场景实操指南

### 场景 1：修改包名、应用名与版本号（制作自己的共存分支）

1. 打开 `host/AndroidManifest.xml`：
   - 修改 `package="com.local.waylith.port.custom"` 为你自己的包名。
   - **必须同步修改** `<provider android:authorities="...">` 中的前缀，否则无法与上游版本或其他分支共存安装。
   - 修改 `android:versionCode`（正整数，每次升级必须递增）与 `android:versionName`（例如 `"0.7.8"`）。
   - 修改 `<application android:label="...">` 为你想要的应用名称。
2. 打开 `host/java/com/local/waylith/port/LauncherActivity.java`：
   - 同步更新 `appVersionName()` 的兜底字符串与 `showOpenSourceDialog()` 中的分支说明。

### 场景 2：更换启动器主题配色、开屏动画或背景图片

1. **主题配色与组件样式**：修改 `host/java/com/local/waylith/port/LauncherUi.java` 中的 `Palette` 颜色定义。
2. **开屏动画与背景素材**：
   - 将图片放入 `host/assets/theme/`（如替换 `gemini_cutout.png` / `gemini_desk.jpg` 或新增自定义素材）。
   - 在 `LaunchSplashOverlay.java` 中通过 `LauncherUi.loadThemeAssetBitmap(ctx, "文件名", maxDim)` 加载。
   - 打包 APK 时确认 `host/assets/theme/*` 被打入 APK 内的 `assets/theme/` 目录。

### 场景 3：新增一个高级设置项，并真正落到游戏引擎里

Port17 的所有参数分为 3 个配置文件，存放于手机 `/sdcard/Android/data/<包名>/files/game/`：
- **`runtime.env`**：CoreCLR 启动前环境变量（重启游戏生效），由 `host/host.c` 读取。
- **`mobile.txt`**：`PortMobile.dll` 运行期开关（支持热更新，无需重启），由 `mobile/Settings.cs` 读取。
- **`vram.txt`**：显存上限（单位 MB，`0` 表示不限；重启游戏生效），由 `host/vulkan/vulkan_interpose.c` 与 `mobile/VramBudget.cs` 共同读取。

**新增一个 `mobile.txt` 开关的标准 4 步**：

1. **启动器 UI**：在 `LauncherActivity.java` 的 `populateAdvJitTab` / `populateAdvEngineTab` / `populateAdvHudTab` 中添加一个开关行，读写 `LauncherBackend.getKv(mob, "yourKey")` / `setKv(mob, "yourKey", "1" 或 "0")`。
2. **恢复默认清单**：在 `LauncherBackend.java` 的 `resetAdvancedRuntimeDefaults()` 中加入 `"yourKey"`，确保「恢复默认」会清理该键。
3. **游戏内消费与热更新**：在 `mobile/*.cs` 中读取 `Settings.Get("yourKey", defaultVal)`，并订阅 `Settings.Changed += ReloadFromSettings;` 实现切回游戏即生效。
4. **自检报告记录**：在 `mobile/Entry.cs` 的 `WriteEngineAudit()` 中加一行状态输出，方便进游戏后在 `logs/engine_audit.txt` 核验参数是否真实生效。

### 场景 4：调整顶部内存悬浮窗或右下角 TPS/FPS 显示

核心代码全部在 `mobile/Counters.cs`：
- **顶部内存悬浮窗（`Counters.OnGui()`）**：
  - **关键避坑**：`AfterUIRootOnGUI()` 执行时坐标空间是 RimWorld 的逻辑坐标系（`UI.screenWidth` = 物理宽 / `Prefs.UIScale`）。**切勿使用 `GUI.matrix = Matrix4x4.identity;`**，否则在高分辨率手机上字体会缩成极小的物理像素。请保持使用：
    ```csharp
    float uiScale = Prefs.UIScale > 0.25f ? Prefs.UIScale : 1f;
    GUI.matrix = Matrix4x4.TRS(Vector3.zero, Quaternion.identity, new Vector3(uiScale, uiScale, 1f));
    ```
  - 仅在 `Event.current.type == EventType.Repaint` 绘制，保证完全不阻挡顶部区域触控。
- **游戏内「设置 → 界面」复选框**：在 `Counters.OptionRow(Listing_Standard listing)` 中增删即可（通过 Harmony Transpiler 自动插在实时时钟选项下方）。

### 场景 5：修改模组管理器筛选、DLC 检测或排序引擎

- **DLC 与模组目录指纹**：`LauncherBackend.java` 中的 `computeModDirsFingerprint()` 对 `game/Data`（含 `About.xml` 的子目录）与 `game/Mods` 生成指纹并存入 `mods_index_cache.json` 的 `"fp"` 字段；新增或删除 Mod/DLC 会自动使旧缓存失效并触发重扫。
- **左栏「未启用模组」展示规则**：`LauncherActivity.java` 中的 `isCoreOfficialMod()` 仅过滤 `ludeon.rimworld` 本体，其他官方 DLC 经 `officialDlcRank()` 排序置顶展示。如需隐藏或自定义分组，修改 `rebuildFilteredModLists()` 即可。
- **智能排序规则**：`RimArchoOrderEngine.java` 负责强/弱边构图与拓扑排序，`RimArchoRules.java` 负责加载内置/在线规则（`communityRules.json` / `observed.json`）。

---

## 三、如何编译与打包 APK

### 1. 完整从零构建（首次推荐）

参考上游 [BUILDING.md](../BUILDING.md)，在 Windows 的 Git Bash 中执行：

```bash
# 1. 自动下载并校验全部工具链（NDK / SDK 34 / JDK 11 / .NET 10 Android / Roslyn / Cecil / NuGet）
./host/fetch-deps.sh

# 2. 全量构建托管程序集、原生库并打出不含游戏文件的测试者 APK
PORT17_KS_PASS=your_password ./host/build-all.sh
```

### 2. 常见增量快速编译（只改了 Java 或 C# 时）

- **只改了 `mobile/*.cs`**（数秒完成）：
  ```bash
  ./mobile/build.sh
  # 输出 build/PortMobile.dll
  ```
- **只改了 `setup/ModPrepRunner.cs`**：
  ```bash
  ./setup/build.sh
  # 输出 build/setup/PortSetup.dll 与 build/setup/PortModPrep.dll
  ```
- **只改了 `workshop/*.cs`**：
  ```bash
  ./workshop/build.sh
  # 输出 build/workshop/PortWorkshop.dll 与 build/workshop/PortWorkshopHost.dll
  ```
- **重打 APK 并签名**：
  ```bash
  PORT17_KS_PASS=your_password PAYLOAD=port ./host/build.sh
  # 输出 build/port17-tester.apk
  ```

### 3. 打包与安装的 4 个核心避坑点

1. **务必更新 `assets/payload.txt` 的首行标记**：`Payload.java` 启动时只比对 APK 内 `assets/payload.txt` 与手机已解压的 `files/payload.txt`。如果你更新了 `PortMobile.dll` 却没改 `payload.txt` 的标记字符串，覆盖安装后手机**不会**重新解压新 DLL！
2. **保留签名密钥（`port17.keystore`）**：Android 要求覆盖安装（`adb install -r`）必须使用与已安装版本相同的签名证书。请把自己的 `port17.keystore` 妥善保存在仓库外（已加入 `.gitignore`），**绝对不要卸载重装**，否则系统会清掉玩家的游戏本体、Mod 和存档。
3. **验证 `PortHooks.dll` 一致性**：如果你是基于已有发行包二次重打包（只替换 `PortMobile.dll` 和 `classes.dex`），请保持目标版本的 `PortHooks.dll` 完整匹配，不要混用不同版本的核心钩子。
4. **安装调试命令**（保留数据覆盖安装）：
   ```bash
   adb install -r path/to/your-custom.apk
   # 实时查看启动器与游戏日志
   adb logcat | grep -i -E "waylith|port17|AndroidRuntime"
   ```

---

## 四、发布与贡献规范

1. **保留开源许可与致谢**：打包分发 APK 时，请保留 `assets/licenses/`（含 `NOTICE.txt` 及各第三方协议原文）和 Ludeon Studios 非官方声明，并保留对上游 `samilry/rimworld-android-port` 及借鉴项目的致谢。
2. **严禁分发游戏文件**：GitHub 仓库和 Releases 中只能上传**不含游戏文件**的宿主/测试者 APK（约 55 MB）。
3. **欢迎提交 PR / Issue**：提交修改前请确保：
   - 所有新增 `mobile.txt` / `runtime.env` 键在 C# 或 C 侧均有实际消费者；
   - Java 源码在 `-source 8 -target 8` 下无报错；
   - 不包含本机绝对路径、设备序列号、个人 API Key 或编译临时文件。
