# 我i科大 Lite (`haust-lite`)

河南科技大学「我i科大」纯原生轻量化 Android 客户端（Kotlin + Jetpack Compose + Material 3）。

## 轻量化亮点

- **体量大幅缩减**：原版 `base.apk` 约 **126.85 MB**，本版本彻底移除 73 MB 3D 数字人模型、百度语音/人脸、腾讯直播、IJKPlayer、5 套后台推送 SDK、友盟统计及 DCloud/Weex 引擎，编译后 Release APK 预计 **3–5 MB**（瘦身 **96%+**）。
- **权限极简**：仅申请 `INTERNET` 与 `ACCESS_NETWORK_STATE`。
- **完整核心功能**：
  - **统一身份认证**：支持学号密码直连（`cas.haust.edu.cn/token/password/passwordLogin`）与 **CAS 网页登录**（自动捕获 `idToken`，兼容验证码 / MFA），并内置**离线预览模式**。
  - **首页**：一卡通余额、图书借阅、校园邮箱、校园天气、常用服务与校园资讯公告。
  - **服务大厅**：分类筛选、关键词搜索、服务收藏，点击任意服务自动通过内置 WebView + CAS SSO 免密打开。
  - **课表与日程**：按教学周切换课表、查看课程详情、新增个人日程。
  - **消息与待办**：校园通知（支持一键全部已读）与事务中心（我的待办 / 已办 / 申请）。
  - **我的**：个人资料、深色模式切换、直达官方 H5 门户与安全中心。

## 如何打包 APK

### 方式一：Android Studio（推荐）
1. 使用 Android Studio（Ladybug 或更新版本）打开 `haust-lite` 目录。
2. 等待 Gradle Sync 完成，点击 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**。
3. 生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 方式二：GitHub Actions 零配置云编译（本机无需安装 Android SDK）
1. 将 `haust-lite` 目录推送到你的 GitHub 仓库（公开或私有均可）。
2. 进入仓库 **Actions -> Build HaustLite APK -> Run workflow**。
3. 约 2 分钟后在 Artifacts 中直接下载 `haust-lite-debug-apk`。
