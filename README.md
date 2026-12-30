# RimeGua

**在安卓手机和平板上本地运行电脑版 RimWorld 1.7。**

[下载 1.0.8](https://github.com/buq77624-lgtm/rimworld-android-port/releases/tag/v1.0.8) · [开始使用](#开始使用) · [开发指南](docs/CUSTOMIZING.md) · [English](#english)

![RimeGua 启动器殖民地主题插画](host/assets/theme/colony_camp.png)

如果你想在手机上接着玩电脑上的殖民地，又不想每次换模组都连电脑，RimeGua 就是为这件事做的。

能在安卓上跑起来，靠的是上游 [Port17](https://github.com/samilry/rimworld-android-port)。它接上了游戏的窗口、Vulkan 渲染和 PC 模组运行环境。RimeGua 在这个基础上做了一个中文启动器，把导入游戏、换版本、排模组、管存档这些事放到手机上。

安装包不带游戏和 DLC。你需要从自己的电脑上导入正版游戏文件。导入后可以离线玩，下载工坊模组和在线翻译时才需要联网。

## 开始使用

1. 准备支持 Vulkan 的 **ARM64** 安卓设备，系统为 **Android 8.0 或更新版本**。1.0.8 的适配目标为 **RimWorld 1.7.5041**。
2. 下载签名 APK。同包名、同签名的旧版 RimeGua 可直接覆盖安装。重要存档可先在「存档」备份。
3. 把电脑上的游戏目录打成标准 ZIP，复制到安卓设备。在启动器导入本体，确认识别出的版本和 DLC。
4. 打开「模组」，先导入模组 ZIP，再导入对应排序文件。检查缺失前置和冲突，保存排序。带程序集的模组可提前执行离线预编译。
5. 回到首页启动游戏。遇到黑屏、闪退或红字，可从启动器导出日志，在 Issue 里注明游戏版本、设备型号、模组列表和复现步骤。

## 打开启动器以后

手机竖屏下的常用入口如下。横屏或平板会显示更多分栏内容。

| 入口 | 常用操作 |
| --- | --- |
| 首页 | 启动游戏、切换性能模式、导入模组或存档、查看任务和下载队列。升级保留自定义布局，点「编辑首页 → 还原 → 完成」可套用新布局。 |
| 存档 | 在游戏存档、游戏版本与启动器之间切换。读档前可核对游戏版本和模组。 |
| 模组 | 检查前置、拖动调序、导入导出 RML、保存快照。点本地模组可以搜索条目或缺失前置、切换更新来源。 |
| 工坊 | 浏览 Steam 创意工坊、查看订阅、管理下载和更新。也可导入自己的模组源列表。下载完成后到「模组」启用并保存排序。 |
| 翻译 | 配置翻译接口，扫描未汉化词条、编辑译文或分析报错日志。 |
| 文件 | 浏览或导出文件、检查备份、优化贴图、查看存储占用。 |
| 顶部「外观」 | 极简、双子星、夏莱 BA 各自记住明暗。壁纸、启动动画和预览也在这里。 |
| 顶部「设置」 | 搜索「圆角」「帧率」「HUD」「预编译」等关键词，直接打开相应工具。 |

### 手机圆角挡住了按钮

在「首页 → 显示区域」选择小圆角或大圆角，按需微调左右、上下留边。依次试点四角，确认能触摸后保存。完整退出游戏，重新启动后生效。默认全屏，可随时在同一处恢复。[校准方法](docs/LAUNCHER-WORKSHOP.md#给游戏画面留出圆角空间) · [搜索前置与更新来源](docs/LAUNCHER-WORKSHOP.md#从模组管理搜索条目和前置)

「模组 → 方案与工具 → 离线预编译与体检」可提前处理带程序集的模组。下次启动能否复用缓存取决于模组文件和预处理规则是否有变化。自动排序后仍可按模组作者的要求手动调整。

## 进游戏后怎么操作

游戏内支持调整虚拟按键、双摇杆和 HUD 尺寸。图形选项提供帧率上限、运行策略与「最近采样」，可查看游戏更新频率、TPS、长帧及 GC 停顿。游戏速度优先模式下，触控时会暂时压缩单帧分给模拟的时间，以改善响应。

性能预设有极速、均衡和省内存三档。平时可以从均衡开始。省内存会更早释放暂时没用到的资源，重新用到时可能要多等一会儿。大档跑得怎么样，也跟机型、温度和模组搭配有关。

**TPS+ 2.0.3** 是可选的独立模组，主要减少小人找工作时的重复查询。可以在「方案与工具」安装内置版，或导入 Release 的独立 ZIP。先启用 Harmony，TPS+ 只留一份，并避免与 RimTurbo 或独立 MP+ 同时开启。实验性的预约末轮检查默认关闭，游戏内可用 60 秒开关对比查看跳过的查询、TPS 和长帧。[TPS+ 使用说明](mods/RimeGuaTPS/README.md)

## 我的游戏和模组能用吗？

1.0.8 主要适配游戏 1.7.5041。PC 模组可以直接按原目录导入，需要兼容处理的程序集由 ModPrep 准备。遇到红字，可以先看是不是少了前置。有些带原生扩展的模组，或者改到同一段游戏逻辑的模组，可能还要单独排查。模组「历史版本」只使用设备上已有的备份，回退前会保留当前版本。

## 代码结构

```mermaid
flowchart LR
  A["自己的 PC 本体与模组"] --> B["RimeGua 启动器"]
  B --> C["本体导入与模组预处理"]
  C --> D["Port17 安卓宿主 · CoreCLR · Vulkan"]
  D --> E["RimWorld 1.7 · 触控与 HUD"]
  F["可选 TPS+ 模组"] --> E
```

| 目录 | 职责 |
| --- | --- |
| [host/](host/) | Android 启动器、后台服务、原生宿主和 Vulkan 拦截层 |
| [setup/](setup/) · [patch/](patch/) · [hooks/](hooks/) | 本体导入、ModPrep 规则、运行时兼容和启动钩子 |
| [mobile/](mobile/) | 游戏内触控、HUD、帧率策略与性能诊断 |
| [workshop/](workshop/) | Steam 创意工坊下载服务 |
| [mods/RimeGuaTPS/](mods/RimeGuaTPS/) | 独立 TPS+ 模组 |

[源码构建](BUILDING.md) · [二次开发指南](docs/CUSTOMIZING.md) · [1.0.8 实现与验证记录](docs/ROADMAP-108.md) · [上游技术文档](docs/TECHNICAL.md) · [历史更新](CHANGELOG.md)

## 致谢与许可

| 项目 | 仓库 / 地址 | 借鉴与参考内容 |
|---|---|---|
| **Port17（上游核心）** | [samilry/rimworld-android-port](https://github.com/samilry/rimworld-android-port) | MIT 开源上游核心移植：.NET 10 CoreCLR、Waylith / Vulkan / GLFW / 音频原生层、`PortHooks` / `PortMobile` / `PortSetup` / `PortWorkshop` 基础架构 |
| **RimArcho** | [ToumanLin/RimArcho](https://github.com/ToumanLin/RimArcho) | 模组智能排序算法、强/弱拓扑约束分级与日志语料约束权重表（`observed.json`）、多版本管理及红字排错思路（见 `RimArchoOrderEngine.java` / `RimArchoRules.java`） |
| **RimCrow** | [Inky-Feather/RimCrow](https://github.com/Inky-Feather/RimCrow) | 双栏交互式模组工作台布局、模组缩略图缓存、依赖与异常高亮、拖拽排序、多方案/快照备份、贴图优化与日志分组诊断等桌面端模组管理器交互设计 |
| **AI 智能汉化网络（ATC）** | [as5611198/RimWorld-Auto-AI-Translation-Core](https://github.com/as5611198/RimWorld-Auto-AI-Translation-Core) · [Steam 工坊](https://steamcommunity.com/sharedfiles/filedetails/?id=3721659501) | 多 AI 供应商 / OpenAI 兼容接口接入、自动扫描 `Keyed` / `DefInjected` / `Defs` 未汉化词条、占位符与 XML 标签安全校验及边玩边译体验（见 `AiTranslateService.java`） |
| **RimSort & 社区排序规则库** | [RimSort/RimSort](https://github.com/RimSort/RimSort) · [RimSort/Community-Rules-Database](https://github.com/RimSort/Community-Rules-Database) | 社区模组排序规则库（`communityRules.json`）、`loadTop` / `loadBottom` 层级规范及模组排序规则生态 |

本仓库代码采用 [MIT 许可](LICENSE)。第三方组件按各自许可分发，详见 [许可目录](host/licenses/) 和 [NOTICE](host/licenses/NOTICE.txt)。RimWorld 是 Ludeon Studios 的商标，本项目与 Ludeon Studios 无关。游戏文件由玩家自行提供，第三方模组归各自作者所有。

## English

RimeGua is an unofficial launcher and fork of [Port17](https://github.com/samilry/rimworld-android-port) for running the PC build of RimWorld locally on ARM64 Android devices with Vulkan. Release 1.0.8 targets RimWorld 1.7.5041. Import your own legally obtained PC game and DLC files.

The launcher supports game-version switching, saves, load-order editing, offline mod preparation, Steam Workshop downloads, translation tools, and file management. The optional TPS+ mod reduces repeated work queries and includes an in-game comparison tool.

[Downloads](https://github.com/buq77624-lgtm/rimworld-android-port/releases/tag/v1.0.8) · [Build instructions](BUILDING.md#english) · [Port17 technical overview](docs/OVERVIEW.en.md) · [License](LICENSE)
