# F_15 Android 应用内更新

状态为 Android 已实现，更新于 2026-12-04。iOS 安装包使用 Apple 对应的分发体系。本档适用于从项目仓库下载的 Android APK。

## 用户场景与行为契约

App 显示首帧并进入前台后，异步查询 GitHub 和 GitCode 的正式发行版。自动检查成功后间隔六小时，同一版本选择「稍后」后在二十四小时内不重复弹窗。用户也可以打开「设置 → 应用版本 → 检查更新」，手动刷新并看到检查结果。联网失败时，自动检查静默结束，后续到前台可再试。

App 按 Android 的 `versionCode` 选择能在当前系统安装的较新版本，并展示对应 Release 的更新说明。用户点「下载更新」后可查看进度或取消。下载完成后，App 先验证安装包，再提供「安装更新」。首次需要允许纸蝴蝶安装应用时，界面会打开对应的系统设置。返回后可继续安装，最终由用户在 Android 安装界面确认。

## 设计决定与实际实现

- 两个站点的公共 Release 接口分别查询。预发布、草稿、当前或更旧的包及系统版本不满足的包不出现在提示里。两个站点同一版本的 APK 必须有相同的 SHA-256 才能互相作为下载备用。 [Release 查询和下载](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/updates/ReleaseUpdates.kt)
- 下载写入应用私有缓存。App 校验 SHA-256、包名、版本号及当前安装证书，随后通过 FileProvider 把安装包交给系统。验证失败时删除暂存文件并允许重试。 [前台与安装状态](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/updates/UpdateViewModel.kt) · [系统安装权限](https://developer.android.com/reference/android/content/pm/PackageManager#canRequestPackageInstalls())
- 发布时从已签名的 APK 自动生成 `update.json` 和 `SHA256SUMS.txt`。流水线或维护者将同一个 APK 和这两份附件加到同一 tag 的两仓 Release。更新说明取自 Release 正文。 [附件生成工具](../../Tools/prepare_android_update.py)

## 准备发布附件

日常发版从标签触发的 CI 构建开始。维护者在发布 Mac 签名后，由脚本向双仓投递同一套附件和发行说明。[CI 与双仓发布步骤](../RELEASING.md)

已有正式签名安装包时，也能单独生成两份更新附件。在项目根目录执行下面的命令，将路径换成正式签名的 APK。

```bash
python3 Tools/prepare_android_update.py /path/to/PaperButterfly-1.0.0-android.apk \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0"
```

上传同目录的 APK、`update.json` 和 `SHA256SUMS.txt`，将 Release tag 设成脚本输出的版本，例如 `v1.0.0`。后续版本递增 `versionCode`，使用原发布证书签名。两边附件就绪后再标为正式发行版。

## 验收与遗留

见[Android 应用内更新验证](VALIDATION.md#android-应用内更新)。更新检查自 v1.0.0 随包提供。下载任务由当前进程保管，进程退出后可以重新检查并下载。发布证书轮换和实体设备厂商安装流程待验证。
