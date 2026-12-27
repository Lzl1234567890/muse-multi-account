# Muse 多账号管理器（安卓原生 Kotlin）

在同一台安卓手机上管理多个 Muse 账号，每个账号独立隔离、互不串号，登录态只存本机。

## 功能

- 内置 WebView 打开 https://muse.ai
- 添加账号（只填名称，不预先输入密码）、删除账号（二次确认并清除该账号全部 Web 数据）
- 左侧账号列表（抽屉）切换账号；当前账号高亮；长按删除
- 加载进度、加载失败重试、刷新、回主页、返回键先退网页历史
- 文件选择上传、下载（带本账号 Cookie）、弹窗窗口（OAuth）在同账号内处理
- 冷启动保留账号列表与各账号登录态
- 最多 12 个账号

## 架构说明（为什么能真隔离）

Android 同一进程内所有 WebView 共享同一套 Cookie/Storage：`CookieManager` 是进程级单例，
LocalStorage / IndexedDB / Cache / Service Worker 也按进程的数据目录存放。
因此「同一个 WebView 清 Cookie 再切换」不是隔离，会丢登录态且会串号，本工程不采用。

本工程采用 **每账号独立进程 + 独立 WebView 数据目录**：

1. 每个账号分配一个槽位（0–11），Manifest 中每个槽位有独立 Activity，
   运行在独立进程 `:acc0` … `:acc11`，各自独立任务栈。
2. 进程启动时（`MuseMultiApp.onCreate`，任何 WebView 创建之前）调用
   `WebView.setDataDirectorySuffix("acc<槽位>")`，该进程的全部 Web 数据落入
   独立目录 `app_webview_acc<槽位>`。Cookie、LocalStorage、SessionStorage、
   IndexedDB、Cache、Service Worker 全部随目录物理隔离。
3. 切换账号 = 启动另一槽位的 Activity（另一进程），绝不在同一 WebView 里换 Cookie。
   当前账号进程保留后台，系统内存不足时自行回收；登录态已落盘（页面加载完成与
   onPause 时 `CookieManager.flush()`），回收不丢登录。
4. 后缀与槽位绑定而非账号 id：Application 阶段拿不到 Intent，不知道是哪个账号，
   但槽位与进程一一对应。槽位复用前，旧账号数据必须先由 `ClearAccountActivity`
   在该账号自己的进程中清除（官方 API 清 Cookie/WebStorage/缓存 + 物理删除
   `app_webview_acc<槽位>` 目录），清除完成前元数据不删除、槽位不释放，
   新账号不可能复用未清干净的目录。清除后杀掉该进程，防止引擎把数据写回。
5. 主进程只显示账号列表、从不创建 WebView，不存在未隔离的默认 Profile 被误用。
6. 账号元数据（id/名称/槽位/时间戳，不含任何凭据）经只在主进程运行的
   ContentProvider 串行读写（SharedPreferences 不支持多进程安全），
   原子写文件 `filesDir/accounts.json`，多进程并发不写坏。

### 为什么不用 AndroidX WebKit 多 Profile

`androidx.webkit.ProfileStore`（`MULTI_PROFILE`）依赖设备 WebView 提供方是否支持该特性，
需运行时检测，不支持的设备无法隔离。本方案只依赖 API 28+ 的系统 API，
在所有 Android 9+ 设备上行为一致。代价：账号数上限 12（进程数）、
每账号一个进程占内存（后台进程会被系统回收）。

### 能力边界

- 最低系统 Android 9（API 28）：`setDataDirectorySuffix` 与 `Application.getProcessName` 的下限。
- 不绕过 Muse 的登录验证、验证码或访问控制；登录流程与网页版一致。
- 摄像头/麦克风/定位一律拒绝（未声明相关权限）。

## 隐私与安全

- 无自有后端、无云同步、无统计/广告/崩溃上报 SDK、无第三方账号服务。
- 只申请 `INTERNET` 与 `ACCESS_NETWORK_STATE` 两个权限（WebView 访问 muse.ai 必需）。
- 登录态只存本机；`allowBackup=false` 且数据提取规则排除全部数据，云备份/换机迁移不带走。
- 不抓取、不导出、不展示 Cookie/Token/密码；日志不输出敏感信息；不注入 JS 接口。
- WebView 安全配置：禁止文件/内容访问、禁止混合内容（`MIXED_CONTENT_NEVER_ALLOW`）、
  开启安全浏览、SSL 错误直接取消不继续、危险 scheme（file/content/javascript）拦截、
  外部链接交给系统打开。
- 第三方 Cookie 仅在本账号 Profile 内生效（Google 登录跳转需要），不跨账号。

## 工程结构

```
muse-multi-account/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/   Gradle Wrapper 8.7
├── app/
│   ├── build.gradle.kts          compileSdk 35 / targetSdk 35 / minSdk 28
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/lzl/musemulti/
│       │   │   ├── MuseMultiApp.kt        进程后缀隔离入口
│       │   │   ├── data/                   Account / AccountProvider / AccountRepository
│       │   │   ├── ui/                     MainActivity / AccountActivity /
│       │   │   │                           ClearAccountActivity / SlotActivities（12 槽位）
│       │   │   └── web/MuseWebView.kt      WebView 安全配置
│       │   └── res/                        布局/主题/图标/数据提取规则
│       ├── test/                           单元测试（名称校验、槽位分配）
│       └── androidTest/                    仪器测试（元数据增删、槽位复用）
└── README.md
```

依赖（仅官方库）：AndroidX AppCompat 1.7.0、Core-KTX 1.13.1、DrawerLayout 1.2.0；
测试 JUnit 4.13.2、AndroidX Test。无其他第三方依赖。

版本：JDK 17、Gradle 8.7、Android Gradle Plugin 8.5.2、Kotlin 2.0.20。

## 构建与打包

### 环境准备

1. 安装 JDK 17（或 Android Studio 自带 JBR 17）。
2. 安装 Android SDK：platforms;android-35、build-tools;35.0.0（Android Studio SDK Manager 勾选即可）。
3. 工程根目录建 `local.properties`（本机文件，不要提交）：
   - Windows：`sdk.dir=C\:\\Users\\你的用户名\\AppData\\Local\\Android\\Sdk`
   - macOS：`sdk.dir=/Users/你的用户名/Library/Android/sdk`
   - Linux：`sdk.dir=/home/你的用户名/Android/Sdk`

### 命令行构建

Windows（PowerShell / CMD，在工程根目录）：

```bat
gradlew.bat assembleDebug
gradlew.bat testDebugUnitTest
```

macOS / Linux：

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Debug APK 输出：`app/build/outputs/apk/debug/app-debug.apk`
安装到手机：`adb install -r app/build/outputs/apk/debug/app-debug.apk`
（或把 APK 传到手机点开安装，允许「安装未知应用」）。

### Release 签名 APK

1. 生成自己的签名密钥（只做一次，妥善保管，丢了无法覆盖升级）：

```bash
keytool -genkeypair -v -keystore release.keystore -alias muse-multi -keyalg RSA -keysize 2048 -validity 10000
```

2. 在 `app/build.gradle.kts` 的 `android {}` 中加入（密码从环境变量或本地
   `keystore.properties` 读取，不要硬编码提交）：

```kotlin
signingConfigs {
    create("release") {
        storeFile = file("../release.keystore")
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = "muse-multi"
        keyPassword = System.getenv("KEY_PASSWORD")
    }
}
buildTypes {
    release {
        signingConfig = signingConfigs.getByName("release")
        // 其余保持原有配置
    }
}
```

3. 构建：`./gradlew assembleRelease`（Windows 用 `gradlew.bat`）。
   输出：`app/build/outputs/apk/release/app-release.apk`。
   未配置签名时该目录产出的是未签名包，不能直接安装。

### Android Studio

File → Open 选择工程根目录，等待 Gradle 同步，连接真机或模拟器点 Run 即可；
Build → Generate Signed App Bundle / APK 可走图形化签名打包。

## 人工验收清单

真实网站登录隔离无法可靠自动化，请在真机上逐项验证：

- [ ] 添加账号 A、B，分别登录两个不同的 Muse 账号
- [ ] A → B → A 多次切换，两边始终保持各自身份，不串号、不要求重新登录
- [ ] 强制停止应用后重新打开，账号列表与各账号登录态正确
- [ ] 设备重启后再次验证隔离与持久化
- [ ] 删除 B 后重新添加账号 C，C 是未登录状态（不继承 B 的登录态），A 不受影响
- [ ] 同名账号可添加且互不影响；空名称、超长名称（>30 字）被拦截并提示
- [ ] 快速连续切换账号不崩溃、不串号
- [ ] 断网打开页面显示失败提示与重试；恢复网络后重试可加载
- [ ] 文件上传（附件）可选择文件；下载文件能完成
- [ ] Google 登录跳转/弹窗在应用内完成，不跳到外部浏览器丢登录态
- [ ] 抓包或 Android Studio Profiler 网络检查：除 muse.ai 及其页面资源外，
      应用自身无额外上传请求

单元测试：`./gradlew testDebugUnitTest`（名称校验、槽位分配）。
仪器测试：连接真机后 `./gradlew connectedDebugAndroidTest`（元数据增删与槽位复用）。
