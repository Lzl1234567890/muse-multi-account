# Muse 多账号管理器

[**下载 Android 版 1.8.1（APK）**](https://github.com/Lzl1234567890/muse-multi-account/releases/download/v1.8.1/muse-multi-1.8.1.apk) · [更新说明和源码](https://github.com/Lzl1234567890/muse-multi-account/releases/tag/v1.8.1)

Android 9 及以上可用。手机用户点上面的 APK 链接即可安装，无需编译源码。

> 升级前请注意签名。安装过同签名 1.8.0 的用户可以直接覆盖安装。如果系统提示签名冲突，请保留原应用，卸载会清除本机登录数据。

![平台](https://img.shields.io/badge/Android-9.0%2B-green)
![语言](https://img.shields.io/badge/Kotlin-原生-blue)
![协议](https://img.shields.io/badge/License-MIT-yellow)

> 本项目是非官方的第三方开源工具，与 Muse / Meta 无关。Muse 是其所有者的商标。

## 这是什么

在同一台安卓手机上管理最多 20 个账号，每个账号都有独立进程和网页数据目录。在主空间安装后就能添加账号，无需开启系统分身。应用仍然需要手机能正常访问 [muse.ai](https://muse.ai)。

## 功能

- **多账号真隔离**：最多 20 个账号，Cookie、本地存储、缓存全部按账号分开，不串号
- **添加 / 删除账号**：添加只填个名字（密码在网页里正常登录）；删除时二次确认，并彻底清除该账号在本机的全部登录数据
- **切后台不掉登录**：去邮箱看验证码、切去别的 App 再回来，页面不重载，登录流程不断
- **苹果风界面**：简洁导航、圆角弹窗和深色模式
- **首次引导**：hello 开屏 → 选择语言（中文 / English，下一步确认防误点）→ 分步指引
- **指挥官模式**（默认关，首次打开红字风险警告）：分段派活（多段提示词依次发给不同账号）或一段群发给多个账号
- **账号管理**：备注、置顶、搜索、清缓存、额度手动记录、按账号记录代理设置
- **加密备份**：导出 / 导入账号配置（PBKDF2 + AES-GCM，不含登录态）
- **项目看板**：待办 / 进行中 / 待验收 / 已完成四列，可标注派给哪个账号
- **检查更新**：查 GitHub 最新 Release；关于页含版本与隐私说明
- **账号异常自动恢复**：索引异常时核对备份和账号归属，无法安全恢复时暂停操作
- **网页功能齐全**：文件上传、下载、Google 登录弹窗都在应用内完成；加载进度、失败重试、刷新、回主页、返回键先退网页历史
- **冷启动保留**：杀掉应用、重启手机后，账号列表和各账号登录态都在

当前工程为 **1.8.1**（versionCode 34）。

## 保存图片和视频

使用网页的下载按钮，或长按网页中的图片并点“保存”。每个账号同时保存一个文件。等应用显示“已保存到”后再关闭页面。网页自己的保存提示无法确认手机是否已写入文件。

- 在相册的 Muse 文件夹或文件管理器的 `Pictures/Muse` 中查看图片。视频保存在 `Movies/Muse`，其他文件保存在 `Download/Muse`。
- 支持直接文件链接、页面临时 Blob 和 Base64 数据。链接已失效时重新打开原图再试。流媒体播放列表无法直接保存为完整视频。
- 文件保存在手机公共目录。删除账号不会删除已保存的文件。

## 安装

要求：Android 9.0（API 28）及以上。

### 方式一：下载 APK（推荐）

1. 下载 [muse-multi-1.8.1.apk](https://github.com/Lzl1234567890/muse-multi-account/releases/download/v1.8.1/muse-multi-1.8.1.apk)，或在 [Releases](https://github.com/Lzl1234567890/muse-multi-account/releases) 的 Assets 中选择以 `.apk` 结尾的文件。
2. 传到手机点开安装，系统提示时允许「安装未知应用」
3. 打开 App → 添加账号 → 起个名字 → 在网页里正常登录即可

覆盖安装需要相同的包名和签名。签名不匹配时请保留原应用，卸载会删掉全部登录数据。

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

登录在网站页面中完成。请妥善保管你主动导出的账号备份和搬家包，不要将它们发送给他人。

- 网页、文件下载和检查更新需要联网。应用声明 `INTERNET` 和 `ACCESS_NETWORK_STATE`。
- 仅 Android 9 保存文件时请求写入共享存储的权限。Android 10 及以上通过 MediaStore 保存，无需申请存储权限。
- 同源 HTTPS 下载仅在首次请求中使用当前账号对应地址的 Cookie。跳转后不转发 Cookie。页面临时文件按块读取，不向网页开放原生 JS 接口。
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
网页登录数据默认存放在手机上。请核对登录域名，只安装可信来源的版本。源码公开，可自行审计和编译。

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

早期版本的底部导航「磨砂透镜」动效源自开源库 xiaxia-motion-library（MIT），
原生重写，版权说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
