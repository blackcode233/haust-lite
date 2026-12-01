# 河南科技大学「我i科大」APK 逆向架构分析与轻量化方案

## 1. 原版 APK（`base.apk`）体量与臃肿来源分析

原版安装包大小：**126.85 MB**（1768 个文件，3 个 DEX 共 24,325 个类），底层为 **树维（Supwisdom）SuperApp** 定制版。

| 目录 / 文件 | 解压后大小 | 实际内容与臃肿原因 | 轻量化处理 |
| :--- | :---: | :--- | :--- |
| `lib/` (75 个 `.so`) | **137.09 MB** | 百度语音 (`libBaiduSpeechSDK`)、百度人脸活体 (`libFaceSDK`)、腾讯直播 (`libliteavsdk`, `libtxffmpeg`)、IJKPlayer (`libijkffmpeg`)、深信服 VPN (`libsangforsdk`)、友盟统计、DCloud/Weex 引擎等 | **全部移除**（纯 Kotlin + 系统 WebView） |
| `assets/SZR.zip` | **73.39 MB** (压缩 22.38 MB) | 3D 数字人模型 `SZR.glb`（AI 助手数字人渲染） | **全部移除** |
| `assets/__UNI__AA068AD.wgt` | **8.81 MB** | 主业务前端包（基于 **uni-app** 的 `SUPPER-APP`） | 用原生 Jetpack Compose 重写核心页面 |
| `assets/__UNI__EBA5DD5.wgt` | **0.78 MB** | 环信 IM 聊天模块 | 按需移除 |
| `classes*.dex` (3 个) | **25.01 MB** | 包含华为/小米/OPPO/vivo/个推 **5 套推送 SDK**、支付宝 mPaaS/Nebula、高德定位、BouncyCastle、Weex 等 | **全部移除**，仅保留核心网络与 UI |
| `res/` | **16.10 MB** | 多套 SDK 的冗余图片与布局资源 | 原生 Material 3 矢量图标替代 |

> **结论**：原版 App 超过 **92%** 的体积来自非核心的重型第三方 SDK 与 3D 数字人资源；真正的核心校园功能（服务大厅、课表/日程、资讯、一卡通/图书、消息、待办）完全通过标准的 **HTTPS REST API + H5 WebView 单点登录** 实现。

---

## 2. 核心架构与真实后端接口

原版 App 的所有业务均直连河南科技大学官方微服务集群，统一通过 HTTP 请求头 **`X-Id-Token: <JWT>`** 鉴权：

### 2.1 六大后端服务地址

| 模块 | Base URL | 说明 |
| :--- | :--- | :--- |
| 统一身份认证 (CAS / Token) | `https://cas.haust.edu.cn/cas/`<br>`https://cas.haust.edu.cn/token/` | 账号密码登录获取 JWT `idToken`，以及 H5 服务的 CAS 单点登录跳转 |
| 门户与校园数据 (Portal API) | `https://i.haust.edu.cn/portal-api/` | 首页、服务大厅、课表日程、校园资讯、一卡通/图书/邮箱卡片、全局搜索 |
| 个人中心 (AuthX) | `https://authx-service.haust.edu.cn/personal/` | 个人资料 (`/api/v1/personal/me/user`)、头像、安全设置、密码/手机号绑定 |
| 消息中心 (Message) | `https://message-service.haust.edu.cn/center/` | 站内通知列表、未读数统计、已读标记、一键全部已读 |
| 事务 / 待办中心 (TTC) | `https://transaction.haust.edu.cn/ttc/`<br>`https://formflow.haust.edu.cn/ttc/` | 我的待办、已办、申请、草稿、个人待办、附件在线预览 |
| SuperApp H5 宿主 | `https://isuperapp.haust.edu.cn/` | 配套 H5 入口 |

### 2.2 各项核心功能实现机制

1. **统一登录与单点登录（SSO）**
   - 原生端调用 `cas.haust.edu.cn/token/password/passwordLogin` 或走 `cas.haust.edu.cn/cas/login` 获取 JWT 格式的 `idToken`。
   - 所有 REST API 请求在 Header 中携带 `X-Id-Token: <idToken>`。
   - 点击服务大厅中的任意 H5 校园服务（教务系统、成绩查询、选课、电费、图书等）时，调用 `toCasLink` 拼接：
     ```
     https://cas.haust.edu.cn/cas/login?service=<encodeURIComponent(serviceUrl)>&idToken=<idToken>
     ```
     在内置 WebView 中打开即可实现全校系统自动免密单点登录。

2. **服务大厅（核心高频入口）**
   - 全量服务：`GET /v2/service/serviceShowAll`、`GET /v1/service/list`
   - 服务分类：`GET /v1/service/tag/list`
   - 我的收藏 / 最近使用 / 热门服务：`GET /v1/service/collect/list`、`GET /v1/service/lastUse/list`、`GET /v1/service/hot/list`
   - 收藏/取消收藏：`/v1/service/collectCancelService`
   - 全局搜索：`/v1/search/globalSearch`

3. **日程与课表（Schedule）**
   - 当前教学周：`GET /v1/calendar/share/schedule/getWeekOfTeaching`
   - 节次时间表：`GET /v1/calendar/share/schedule/getSection`
   - 课表与日程事件：`GET /v1/calendar/share/schedule/getEvents`
   - 个人日程增删改：`/v1/calendar/share/schedule/save`、`/deleteSchedule`

4. **首页校园数据卡片与资讯**
   - 一卡通余额：`GET /v2/personalData/getMyECard`
   - 图书借阅：`GET /v2/personalData/getMyBooks`
   - 校园邮箱：`GET /v2/personalData/getMailbox`
   - 校园天气：`GET /v1/weather/getWeather`
   - 资讯栏目与文章：`GET /v1/cms/Column/getColumnList`、`GET /v3/cms/content/getColumncontents`、`GET /v1/cms/content/getOne`

5. **消息中心与事务待办**
   - 消息列表与未读数：`GET /api/v1/messageCenter/listMessageRecord`、`GET /api/v1/messageCenter/getUnReadedCount`
   - 标记已读 / 全部已读：`/api/v1/messageCenter/messageRecordReaded`、`/api/v1/messageCenter/messageRecordReadedByAccountName`
   - 待办 / 已办 / 我的申请：`GET /v1/transaction/myTodo`、`GET /v1/transaction/myHandle`、`GET /v1/transaction/myApplyAll`

---

## 3. 轻量化版本设计（`haust-lite`）

- **技术栈**：纯原生 **Kotlin + Jetpack Compose + Material 3 + OkHttp + 系统 WebView**
- **保留全部核心功能**：CAS 登录/SSO、首页（一卡通/图书/邮箱/资讯）、服务大厅（分类/搜索/收藏 + WebView 自动单点登录）、周课表与日程、消息与待办、个人中心与深色模式。
- **彻底剔除冗余**：无 3D 数字人、无语音/人脸/直播/音视频 SDK、无 5 套后台保活推送 SDK、无友盟埋点、无 DCloud/Weex 引擎。
- **体积对比**：**126.85 MB → 预计 ~3–5 MB**（瘦身 **96%+**），冷启动速度显著提升，权限极简（仅网络权限）。
