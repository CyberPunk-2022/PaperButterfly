# OpenUI 双端目录与内核探针

本探针在 iOS 模拟器的系统 JavaScriptCore 中加载本地 JS 包和固定储蓄程序。它从默认的 30 年开始，将内核状态 `$years` 设为 10，再比较两次组件树的图表与指标。复跑使用独立的 npm 锁文件。

## 单独复跑 iOS 储蓄用例

需要 macOS、完整 Xcode、一个已启动的 iOS 18 或更高版本模拟器，以及 Node.js 20.19.x 或更新的 20.x，或 22.12 及以上版本。在 PaperButterfly 项目根目录执行以下命令。

```sh
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer bash Tools/openui-probe/run-ios.sh
```

有多个模拟器已启动时，在命令末尾传入目标 UDID。Xcode 位于其他位置时，将 `DEVELOPER_DIR` 指向该安装的 `Contents/Developer`。

脚本将源码和锁文件复制到新建的临时目录，设置 `OPENUI_TELEMETRY_DISABLED=1`，执行 `npm ci` 并构建 JS 包和 iOS 可执行文件。首次安装需要 npm 可访问锁定的软件包。缓存齐全后，在同一命令前加 `npm_config_offline=true` 可离线重建。运行时只对探针进程施加禁止网络的规则。脚本打印从模拟器读回的 JSON，与预期文件逐字段比较，失败时以非零状态退出，成功时输出 `PASS`。[运行入口](run-ios.sh) · [预期输出](expected.json)

## 输入与读数

储蓄输入来自上游提交 `dd45370b3ca785692c4c761cbafe4242421275f6` 中的 `savings` 常量。固定本金 10,000、月末投入 500、年利率 5%。预期输出含曲线点数、本金和期末余额、卡面金额、四个滑块的绑定目标与重置目标。流式解析收完文本后还会比较整棵树是否与一次性解析相同。[本地输入](savings.openui) · [上游原文](https://github.com/thesysdev/open-intelligent-ui/blob/dd45370b3ca785692c4c761cbafe4242421275f6/src/app/gallery/tool-programs.ts#L70-L85) · [样例许可](savings.LICENSE)

构建脚本从固定版本的组件库导入 schema 和函数，将 React 侧的 schema 辅助函数接到 `lang-core`，并替换 Web Markdown 视图依赖。这里验证解析、求值和状态更新。真机控件、重置点击、正常聊天及 Android Release 的验收见实施清单。[探针代码](probe.mjs) · [验证记录](../../docs/features/VALIDATION.md#模式-a-储蓄程序-ios-隔离探针) · [实施清单](../../docs/GENERATIVE_UI_MODE_A_TODO.md)

## 双端目录与历史兼容回归

在项目根目录运行。第一条命令安装探针自己的锁定依赖。第二条生成 Swift、Kotlin 名称与属性表，构建同一批 JS，并用 Node 和已启动的 iOS 模拟器逐项回读 JSON。只跑 Node 或准备 Android 资源时，省略 `-- booted`。独立生成枚举可运行 `npm --prefix Tools/openui-probe run catalog`，结果在探针的 `.build/native/`。

```sh
OPENUI_TELEMETRY_DISABLED=1 npm --prefix Tools/openui-probe ci --include=dev --no-audit --no-fund
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer npm --prefix Tools/openui-probe run compat -- booted
```

Android 需要 JDK 17 或更新的兼容版本、SDK 36、Build Tools 36.0.0、NDK 27.1.12297006、CMake 3.22.1 和一台已连接的设备或模拟器。在生成上述资源后执行以下命令。多设备时，把 `adb devices` 中的序列号作为最后一条命令的参数。

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
android/gradlew -p Tools/openui-probe/android assembleRelease
node Tools/openui-probe/verify-android.mjs
```

独立 APK 使用本地调试签名、Release 配置与包内资源，包名为 `com.xhyyxl.openui.probe`，清单无网络权限。默认构建从 npm 锁定的 `jsc-android@294992.0.0` 取出 C 头文件和带国际化支持的各 ABI 原生库，由 JNI 调用 JSC。两端使用 esbuild 生成的同一批 JS。此包作为 4 KiB 设备上的功能基线，16 KiB 发布验收单独记录。[Android 构建](android/build.gradle.kts) · [上游 JSC 版本](https://github.com/react-native-community/jsc-android-buildscripts/blob/v294992.0.0/package.json) · [选型验证](../../docs/features/VALIDATION.md#模式-a-双端-jsc-选型)

11 项回归覆盖 1 项原生 `BigInt` 精度、4 项旧预算兼容、1 项储蓄求值和 5 项目录解析。旧预算在两版内核上各验一次有效历史消息和一次非法状态声明。目录快照来自固定对标提交，储蓄样例与旧预算各沿用自己的版本和根节点。验证器检查每项的实际结果、数量与顺序。[历史预算消息](../../contracts/v1/examples/budget-history-v1.json) · [全量契约与样例](../../contracts/openui/README.md)
