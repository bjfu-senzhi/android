# 森知平台移动端容器（Android WebView）

本工程为北京林业大学《Java Web 技术》课程设计——**森知野生动植物识别与知识服务平台** Android 端容器（包名 `edu.bjfu.senzhi.android`，`minSdk = 24`），用于承载前端移动端 H5 页面（`/#/m`）并提供原生设备能力桥接。

## 1. 已实现能力

- **全屏安全区 WebView 容器**：适配系统状态栏、底部手势栏与软键盘（`adjustResize` + `WindowInsets.safeDrawing`），支持硬件返回键回退历史与双击退出。
- **服务端 `HttpSession` 登录态持久化**：启用 `CookieManager`（含第三方 Cookie 与 `onPause`/`onStop` 自动刷盘），确保与后端 Tomcat `JSESSIONID` 会话一致。
- **原生 WGS84 GPS 定位桥接（`window.AndroidBridge.getLocation()`）**：
  - 自动检查并申请 `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` 运行时权限；
  - 优先获取最新 GPS/融合定位，超时回退最近有效缓存坐标，保留 6 位小数并返回 `longitude`、`latitude`、`accuracy`、`coordinateSystem: "WGS84"`、`provider`、`timestamp`、`source: "android-bridge"`；
  - 同步开启 WebView 标准 HTML5 `Geolocation` 权限回调。
- **原生相机拍照与多媒体文件上传（`WebChromeClient.onShowFileChooser`）**：
  - 支持图片、音频（WAV/MP3）及文档上传（大文件直传，无 Base64 内存开销）；
  - 图片上传场景自动整合系统相机拍照（基于 `FileProvider` 安全 URI）与相册/文件选择器。
- **多环境服务地址切换**：内置服务器配置弹窗，默认直连云端演示服（`http://81.70.16.110:8080/#/m`，真机/模拟器安装即用），支持一键切换本地 Vite（`10.0.2.2:5173` / ADB 转发 `127.0.0.1:5173`）、Tomcat 8080/2008 或输入任意局域网地址。

## 2. 本地启动与联调步骤

### 方式 A：Android 模拟器联调（推荐开发/演示）

1. 启动后端 Tomcat（默认 `8080` 或 `2008`）及前端开发服务（**务必加 `--host` 监听局域网/宿主网卡**）：
   ```bash
   cd ../frontend
   npm run dev -- --host
   ```
2. 使用 Android Studio 打开本目录 `android/`，等待 Gradle 同步完成。
3. 启动任意 Android 模拟器（API 24+，建议视口宽度 `360dp` 或 `390dp`）并点击 Run。
4. 若本机防火墙或代理导致 `10.0.2.2:5173` 连接超时，可执行端口转发并在 App 中一键切换为 **「ADB 端口转发 · Vite (5173)」**（`http://127.0.0.1:5173/#/m`）：
   ```bash
   adb reverse tcp:5173 tcp:5173
   ```
5. 如需在模拟器中测试 GPS 定位：打开模拟器侧栏 **Extended Controls (`...`) -> Location**，设置或发送任意 WGS84 经纬度（如北京林业大学 `116.345600, 40.000500`）。

### 方式 B：真机局域网联调

1. 确保手机与开发电脑在同一 Wi-Fi 局域网，查询电脑局域网 IP（如 `192.168.1.100`）。
2. 启动前端 `npm run dev -- --host`（或直接将前端 `dist/` 打包合入后端 Tomcat）。
3. 手机安装运行本 App 后，点击连接失败页的 **「切换地址」**（或长按桌面「森知」应用图标 -> **「服务器配置」**），输入 `http://192.168.1.100:5173/#/m`（或 Tomcat 地址）保存即可加载。

## 3. 命令行构建 Debug APK

```bash
./gradlew assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。在 Debug 包下已自动开启 `WebView.setWebContentsDebuggingEnabled(true)`，可通过电脑 Chrome 访问 `chrome://inspect` 实时调试页面 DOM 与网络请求。

## 4. 自动构建与发布 APK（CI/CD）

推送到 GitHub `main` 分支后，GitHub Actions 会自动完成 **版本号递增 → 正式签名打包 → 创建 `v<版本号>` Release 并附上 APK**。

- 版本号自动来自 git：`versionCode = git rev-list --count HEAD`，`versionName = 0.1.<versionCode>`（也可用环境变量 `VERSION_CODE` / `VERSION_NAME` 覆盖）；
- 签名凭据通过仓库 Secrets 注入（`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`），本地则读取根目录 `keystore.properties`；
- 工作流文件：`.github/workflows/android-release.yml`；每一次构建同时上传 Artifact，便于回溯。

首次配置（生成 keystore、转 base64、添加 Secrets、本地打正式包的完整步骤与排错）见 [docs/release.md](docs/release.md)。
