# F_13 静态启动页

状态为已实现。适用于 iOS 和 Android，更新于 2026-12-09。

## 用户场景与行为契约

用户打开纸蝴蝶时，系统启动窗口显示折纸蝴蝶和浅色或深色背景。应用进入本地数据库打开阶段时，按保存的语言显示「纸蝴蝶」或「PaperButterfly」。品牌画面由随包资源组成，离线或尚未配置模型时也能显示。

首帧就绪后，系统交给对话界面。展示时间取决于实际启动耗时。从后台回到正在运行的界面时，沿用系统恢复路径。用户离开启动中的 App 时，也由系统管理进程和视图。

## 设计决定与实际实现

- iOS 使用 LaunchScreen storyboard、矢量图和自动切换的命名颜色。SwiftUI 在打开 SwiftData 容器时显示本地化品牌名，容器就绪后进入根视图。[启动布局](../../PaperButterfly/Resources/LaunchScreen.storyboard) · [App 入口](../../PaperButterfly/App/PaperButterflyApp.swift)
- Android 由 MainActivity 安装 AndroidX SplashScreen，Compose 在 Room 打开期间显示本地化品牌名。两个阶段共用同一矢量图。[启动主题](../../android/app/src/main/res/values/themes.xml) · [Activity 入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/MainActivity.kt)

## 验收与证据

见[双端启动页验证](VALIDATION.md#静态启动页)。验收覆盖浅色和深色冷启动、画面完整性以及首屏交接。

## 遗留与修订

2026-12-04。iOS 从空白启动配置、Android 从系统默认启动画面切换为统一的折纸视觉。实体设备及 Android 8–11 的启动窗口外观待复测。
