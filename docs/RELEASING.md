# CI 与 Android 双仓发布

GitHub 是主仓。推送 `main`、向 `main` 提交 PR 或推送正式版本标签时，[CI](https://github.com/CyberPunk-2022/PaperButterfly/actions/workflows/ci.yml) 会运行 OpenUI 类型检查与测试、Android JVM 单测与调试构建、Swift 包测试和 iOS 模拟器 App 构建。正式标签还会在 iPhone 17 模拟器上跑完整 App 单测。模拟器测试失败时会重试该用例一次。手动运行工作流时，可按需勾选 **Build an unsigned Android release candidate** 或 **Run iOS app tests in the simulator**。

正式标签会生成未签名 APK。维护者在发布 Mac 上确认发版，使用原签名证书生成可安装的 APK，再用同一套附件发布到 GitHub 和 GitCode。贡献者的 PR 及云端 CI 使用只读仓库令牌。发布密钥文件和密码由发布 Mac 保管。

## 发布正式版本

1. 递增 `android/app/build.gradle.kts` 中的 `versionCode`，更新 `versionName`。将改动合入 `main`，等 CI 通过，再为该提交推送与 `versionName` 对应的标签。例如 `versionName = "1.0.1"` 对应 `v1.0.1`。
2. 在 GitHub Actions 找到这次标签推送触发的 CI，确认三项检查通过，并取得运行 ID。GitCode 仓库镜像负责同步标签。若尚未同步，可在 GitCode 的项目设置中进入「仓库镜像」，点击「立即同步」。
3. 在已安装 GitHub CLI、JDK 及 Android Build Tools 36.0.0 的发布 Mac 上，从源码目录运行以下命令。签名工具从登录钥匙串读取密码，使用本机的 `~/Library/Application Support/PaperButterfly/Signing/paperbutterfly-release.p12` 并核对首发证书指纹。输出目录应为新目录，方便保留每个版本的正式附件。

   ```bash
   tag=v1.0.1
   run_id=123456789
   release_dir="$HOME/Downloads/PaperButterfly-$tag"
   python3 Tools/release_android.py prepare "$tag" "$release_dir" --run "$run_id"
   ```

4. 在本机写好公开发行说明并运行发布命令。脚本核对双仓标签、安装包版本、签名与哈希，先准备 GitHub 草稿。若已配置 GitCode 发布凭据，脚本会创建 GitCode 预发布、上传并核对三份附件，然后将两站的 Release 设为正式版。

   ```bash
   python3 Tools/release_android.py publish "$tag" "$release_dir" --notes release-notes.md
   ```

   自动发布使用 Mac 登录钥匙串中的「通用密码」项目。项目名称为 `com.xhyyxl.paperbutterfly.gitcode-release`，账户名为 `paperbutterfly`，密码填入有本仓发行版写入权限的 GitCode 访问令牌。通过钥匙串访问 App 添加即可。未配置凭据时，脚本会保留已准备的 GitHub 草稿。维护者可以在 GitCode 用同一个标签、标题 `纸蝴蝶 PaperButterfly <tag>` 和发行说明发布目录中的 APK、`update.json` 及 `SHA256SUMS.txt`，再重跑同一命令完成 GitHub 发布。

5. 发布命令会核对两站的公开附件哈希和发行说明。之后可以独立复核同一套附件。

   ```bash
   python3 Tools/release_android.py verify "$tag" "$release_dir"
   ```

上传中断后从同一目录重跑发布命令。脚本会保留已经校验一致的附件，遇到同名异内容的文件时会停下。两家平台分别更新发行状态，发布命令可能在其中一家已成功后中断，可以用原文件继续完成。安卓更新发现规则见 [F_15 Android 应用内更新](features/F_15_android-app-updates.md)。

iOS 安装包走 Xcode 的归档和 Apple 分发流程。
