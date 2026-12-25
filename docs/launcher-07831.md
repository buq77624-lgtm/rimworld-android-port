# RimeGua 0.7.8.36 验证记录

Android 包名为 `com.local.waylith.port.custom`，版本码为 64。构建目标为 RimWorld 1.7.5041。保留 0.7.8.30 的应用 ID、签名证书、数据目录、原生库和主题资源。

## 使用

打开「我的首页 → 布局」，直接拖动真实模块顶部的手柄，概览小卡片仍可长按排序。模块可以隐藏，启动卡始终保留。宽屏下可切换整行和自动并排，窄屏下自动单列。宽屏优先填充较短一栏。点完成或切换底栏页面保存，取消或按返回放弃本轮调整。主题横幅只在双子星、夏莱主题显示。底栏样式、角标和左右滑动与 0.7.8.30 一致。

各主题恢复原卡片和对话框。拖动时只改变模块层级和透明度。工坊查询在启动器暂停后不再自行重新排队，游戏窗口销毁时会注销剪贴板监听。

HomeLayoutTest 使用 Android SDK 的 android.jar 和内存偏好替身，验证了 256 种模块显示组合、模块与卡片独立排序、保存前不落盘、宽度和恢复默认。

存档页和目录备份页的复制操作进入后台任务中心。写入临时文件后检查大小和源文件修改时间，再保存为新的 `.rws`。游戏正在写入存档时，建议等保存结束再备份。

## 0.7.8.36 主题横幅

默认、双子星、夏莱的明暗主题各有独立场景。启动器只缓存当前横幅，切换时忽略过期解码结果。沿用 0.7.8.35 运行环境及提取标记。

## 0.7.8.35 的移动端改动

- 移除主页壁纸采样、拖拽折射和弹窗模糊。殖民地横幅来自新生成的插画，在工作线程解码，启动器隐藏后收到内存回收通知时解除引用。
- 内存文字跟随一秒采样刷新，TPS 和 FPS 文字跟随半秒采样刷新。暂停、变速或切换语言时可提前刷新。屏幕位置和相机开孔避让仍在绘制时计算。
- 选项页对 mobile.txt 的强制检查合并到每 250 毫秒最多一次。平时仍按秒检查。编辑 HUD 时不强制刷写。内存回收请求附上进程号，过滤其他进程的旧请求，轮询按 500 毫秒计时。
- 窗口层复用只读屏幕列表，在刷新时按尺寸和刷新率变化替换模式列表。未改 Vulkan 原生库、游戏 Tick、寻路或存档格式，不需要另装模组。

在桌面 .NET 10 模拟 7,200 帧，固定 120 FPS、60 TPS 和内存读数，比较计数器文字处理路径，预热 600 帧后通过 GC.GetAllocatedBytesForCurrentThread 测量。旧逻辑累计分配 7,200,000 字节，新逻辑 85,464 字节。两组都采样 60 次。此测试不包含安卓设备、实际绘制、采样系统调用或游戏逻辑，不能用于推算整机内存或 TPS 增幅。

## 离线验证

| 游戏版本 | 窗口适配器 | 三个程序集的直接引用缺失数 |
| --- | --- | --- |
| 1.7.5014 rev1195 | 内嵌的旧接口版本 | 0 |
| 1.7.5028 rev48 | 标准版 | 0 |
| 1.7.5028 rev893 | 标准版 | 0 |
| 1.7.5041 rev1065 | 标准版 | 0 |

检查从最终安装包提取的 PortMobile、PortHooks 和相应的 PortWindowing。旧接口适配器作为资源嵌在 PortWindowing 内，只在 IPlatform 缺少 DiagnosticTopics 属性时选择。未包含 PC 版游戏程序集。

NameCheck 在四组参考文件中均报告三个按名称查找的疑点。Fit.cs 会先检查旧版 ResolveUIScale 是否存在。MintMenus.cs 实际在模组窗口类型上查找 PostOpen。ContentCheck.cs 实际在动态取得的 ContentPack 上读取 Mounts，读取失败时返回不可读。后两处被静态扫描归到了别的类型。尚需在安卓设备上验证窗口创建、实际切页、前后台切换和模组加载，未单独复测 5036。

本地排序测试覆盖 720 种排列、25,920 次移动、异常偏好恢复、连续备份和源文件缺失。可在仓库根目录运行以下命令。

```sh
mkdir -p build/dashboard-tests
javac -encoding UTF-8 --release 8 -d build/dashboard-tests host/java/com/local/waylith/port/DashboardOrder.java host/java/com/local/waylith/port/SaveBackup.java host/tests/DashboardTest.java
java -cp build/dashboard-tests com.local.waylith.port.DashboardTest
```

## 构建与设备注意事项

- 使用 BUILDING.md 的工具链。将 `WINDOWING_REFS` 指向 5041 游戏引用目录，另设 `LEGACY_WINDOWING_REFS` 指向 5014 引用目录，再运行 `windowing/build.sh`。未提供旧引用时只生成标准版。在运行 `mobile/build.sh` 时设 `BUILT_FOR=1.7.5041`，避免本机旧版 build/game 的版本写入提示。
- 本次安装包复用 0.7.8.30 的运行环境，替换 DEX、版本信息、两个适配程序集和运行环境标记。覆盖后的首次启动会更新运行环境。签名 v2/v3、ZIP CRC、zipalign 和未压缩资源检查均通过。
- 27 个原生库中有 21 个仍含对齐小于 16 KB 的 ELF 加载段。不能保证在 16 KB 页设备上启动。需要替换或重编相应的原生依赖并按 [Android 的 16 KB 页面检查说明](https://developer.android.com/guide/practices/page-sizes) 进行设备测试。
