# F_13 静态启动页

状态为已实现。适用于 iOS 和 Android，更新于 2026-12-04。

## 用户场景与行为契约

用户打开纸蝴蝶时，系统在首屏准备期间显示静态启动页。画面沿用应用图标的折纸蝴蝶，以淡紫或深紫铺底，中央保留蝴蝶和「纸蝴蝶」字样。品牌画面由随包资源组成，离线或尚未配置模型时也能显示。

首帧就绪后，系统交给对话界面。展示时间取决于实际启动耗时。从后台回到正在运行的界面时，沿用系统恢复路径。用户离开启动中的 App 时，也由系统管理进程和视图。

## 设计决定与实际实现

- iOS 使用 LaunchScreen storyboard、矢量图和自动切换的命名颜色。SwiftUI 入口创建 SwiftData 容器并展示根视图。 [启动配置](../../PaperButterfly/Resources/Info.plist) · [启动布局](../../PaperButterfly/Resources/LaunchScreen.storyboard) · [App 入口](../../PaperButterfly/App/PaperButterflyApp.swift)
- Android 由 MainActivity 安装 AndroidX SplashScreen。在 API 31 及以上使用系统启动屏，较早版本通过兼容主题提供启动窗口。居中的图标资源把蝴蝶和字样放在系统遮罩的可见范围内。启动后的 Compose 界面由应用主题控制。 [启动主题](../../android/app/src/main/res/values/themes.xml) · [Activity 入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/MainActivity.kt) · [Android 启动屏文档](https://developer.android.com/develop/ui/views/launch/splash-screen)

## 验收与证据

见[双端启动页验证](VALIDATION.md#静态启动页)。验收覆盖浅色和深色冷启动、画面完整性以及首屏交接。

## 遗留与修订

2026-12-04。iOS 从空白启动配置、Android 从系统默认启动画面切换为统一的折纸视觉。实体设备及 Android 8–11 的启动窗口外观待复测。
