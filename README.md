# Muse 多账号管理器

在同一台安卓手机上同时登录多个 Muse 账号，互不串号，登录态只存在你自己的手机里。

![平台](https://img.shields.io/badge/Android-9.0%2B-green)
![语言](https://img.shields.io/badge/Kotlin-原生-blue)
![协议](https://img.shields.io/badge/License-MIT-yellow)

> 本项目是非官方的第三方开源工具，与 Muse / Meta 无关。Muse 是其所有者的商标。

## 这是什么

官方 App 一台手机只能登一个号，手机分身、隐私空间也分不了。这个 App 换个思路：
内置浏览器打开 [muse.ai](https://muse.ai)，每个账号有自己独立的一套登录数据，
切换账号就像切换浏览器配置文件一样，登好的号一直保持登录，不用反复输密码和验证码。

适合：手里有多个 Muse 账号、想在一台手机上轮流用的人。

## 功能

- **多账号真隔离**：最多 20 个账号，Cookie、本地存储、缓存全部按账号分开，不串号
- **添加 / 删除账号**：添加只填个名字（密码在网页里正常登录）；删除时二次确认，并彻底清除该账号在本机的全部登录数据
- **切后台不掉登录**：去邮箱看验证码、切去别的 App 再回来，页面不重载，登录流程不断
- **苹果风界面**：大标题、液态玻璃、果冻弹性动效、磨砂透镜导航，支持深色模式（点阵弯月玻璃开关）
- **首次引导**：hello 开屏 → 选择语言（中文 / English，下一步确认防误点）→ 分步指引
- **指挥官模式**（默认关，首次打开红字风险警告）：分段派活（多段提示词依次发给不同账号）或一段群发给多个账号
- **账号管理**：备注、置顶、搜索、清缓存、额度手动记录、每号独立代理
- **加密备份**：导出 / 导入账号配置（PBKDF2 + AES-GCM，不含登录态）
- **项目看板**：待办 / 进行中 / 待验收 / 已完成四列，可标注派给哪个账号
- **检查更新**：查 GitHub 最新 Release；关于页含版本与隐私说明
- **账号异常自动恢复**：索引损坏时用备份或每槽归属标记重建，不藏账号
- **网页功能齐全**：文件上传、下载、Google 登录弹窗都在应用内完成；加载进度、失败重试、刷新、回主页、返回键先退网页历史
- **冷启动保留**：杀掉应用、重启手机后，账号列表和各账号登录态都在

当前版本：**1.7.8**（versionCode 23），APK 见 [Releases](https://github.com/Lzl1234567890/muse-multi-account/releases)。

## 截图

待补（账号列表 / 对话页面 / 深色模式）。

## 安装

要求：Android 9.0（API 28）及以上。

### 方式一：下载 APK（推荐）

1. 到 [Releases](https://github.com/Lzl1234567890/muse-multi-account/releases) 下载最新版 APK
2. 传到手机点开安装，系统提示时允许「安装未知应用」
3. 打开 App → 添加账号 → 起个名字 → 在网页里正常登录即可

覆盖安装新版不会丢已绑定的账号；卸载则会删掉全部登录数据。

### 方式二：自己编译

需要 JDK 17 和 Android SDK 35（装 Android Studio 最省事）。

```bash
git clone https://github.com/Lzl1234567890/muse-multi-account.git
cd muse-multi-account
./gradlew assembleDebug        # Windows 用 gradlew.bat
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。
Release 打包：`./gradlew assembleRelease`。正式签名需自备 keystore 并在工程根目录放 `keystore.properties`（storeFile/storePassword/keyAlias/keyPassword），该文件与密钥已被 .gitignore 排除，切勿提交；没有它时 release 包未签名、不能覆盖安装已签名版本。

## 隐私声明

先说结论：**你的账号密码和登录态只存在你自己的手机里，作者收不到，也没地方收。**

- 无自有后端、无云同步、无统计 / 广告 / 崩溃上报 SDK，App 自己不发任何额外网络请求，
  只有内置浏览器在访问 muse.ai 及其页面资源
- 只申请两个权限：`INTERNET`（打开网页）和 `ACCESS_NETWORK_STATE`（判断网络状态）。
  不申请通讯录、定位、摄像头、麦克风、存储等任何权限
- 不抓取、不导出、不展示 Cookie / Token / 密码；不注入 JS 接口；日志不输出敏感信息
- 登录态不参与云备份和换机迁移（`allowBackup=false`，数据提取规则排除全部数据）
- 删除账号时，该账号的 Cookie、本地存储、缓存会被清除并物理删除其数据目录

不放心的话，代码全在这里，自己看、自己编译都行。

## 它是怎么做到的（技术简述）

安卓里同一进程的所有 WebView 共用一套 Cookie 和存储，所以「清 Cookie 再切号」必然串号。
本项目给每个账号一个独立进程 + 独立 WebView 数据目录
（`WebView.setDataDirectorySuffix`，API 28+），切换账号就是切换进程，
各账号数据在文件系统层面物理隔离。删除账号时先在该账号自己的进程里清干净、
删掉数据目录，才释放槽位给新账号，杜绝残留串号。

不用 AndroidX WebKit 多 Profile，是因为它依赖设备 WebView 是否支持该特性，
不支持的手机上没法隔离；本方案在所有 Android 9+ 设备上行为一致。
代价是账号上限 20 个（进程数上限），后台进程会被系统按内存情况回收，
但登录态已落盘，回收不丢登录。

架构要点见上；涉及隔离的改动请按下面「参与贡献」的人工验收项逐项验证。

## 常见问题

**会不会把我的账号偷走？**
不会，也偷不了：没有服务器，登录数据只在本机。源码公开，可自行审计和编译。

**登录验证码怎么办？**
正常在网页里走官方登录流程。切去邮箱看验证码再切回来，页面不会重载。

**为什么最多 20 个账号？**
每个账号占一个独立进程，20 是预设的槽位上限，对绝大多数人够用。

**支持 iOS 吗？**
不支持，安卓原生 Kotlin 工程。iOS 系统也不允许这种隔离方式。

**这是官方 App 吗？**
不是。非官方开源工具，只是把 muse.ai 网页版装进了一个多账号隔离的壳里，
不绕过任何登录验证、验证码或访问控制。

## 参与贡献

欢迎提 Issue 和 Pull Request。改代码前请先跑一遍单元测试：

```bash
./gradlew testDebugUnitTest
```

涉及登录隔离的改动，请在真机上逐项验证：双账号切换不串号、删号后新号不继承旧登录态（关键两项）、覆盖安装不丢账号、切后台看验证码回来页面还在。

## 开源协议

[MIT](LICENSE) © Lzl

可以自由使用、修改、分发，包括商用；保留版权声明即可。软件按「现状」提供，不作任何担保。

## 支持作者

左边圆圈菜单里有「❤ 支持作者」入口，完全自愿，内含作者微信赞赏码。
fork 可替换 `res/drawable-nodpi/support_qr.jpg`、改文案，
或把 `SupportConfig.ENABLED`（见 `ui/Support.kt`）设为 `false` 关掉入口。
用户也可在弹窗里关掉入口显示。

底部导航「磨砂透镜」动效源自开源库 xiaxia-motion-library（MIT），
原生重写，版权说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
