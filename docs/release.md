# 自动构建与发布 APK（CI/CD）

推送到 `main` 分支后，GitHub Actions 会自动：升版本号 → 用正式签名打包 → 上传 Artifact → 创建 `v<版本号>` 标签和 GitHub Release，并把 APK 挂到 Release 里。
> **当前状态（2026-12-10）**：本仓库已配置完成 —— 4 个签名 Secrets 已写入，`v0.1.3`、`v0.1.4` 已通过流水线自动发布并验签成功。本地签名文件为仓库根目录 `release.jks`，口令与别名记录在同目录 `keystore.properties`（两者均被 git 忽略），**请立即把这两个文件备份到密码管理器/私密存储**：GitHub Secrets 只能写入不能读回，keystore 一旦丢失将无法再覆盖升级已安装的应用。


## 1. 版本号规则

版本号不再手写，由 `app/build.gradle.kts` 计算：

| 字段 | 来源 | 示例 |
| --- | --- | --- |
| `versionCode` | `git rev-list --count HEAD`（提交总数），CI 与本地一致 | `57` |
| `versionName` | `0.1.<versionCode>` | `0.1.57` |

- 每次 push 都会因为多一个提交而让版本号变大，满足 Android「升级包 versionCode 必须不小于已安装版本」的要求。
- 需要临时指定版本（如发 `1.0.0`）时，设置环境变量后构建即可，无需改代码：

```bash
VERSION_CODE=1000 VERSION_NAME=1.0.0 ./gradlew :app:assembleRelease   # macOS / Linux
$env:VERSION_CODE=1000; $env:VERSION_NAME="1.0.0"; ./gradlew.bat :app:assembleRelease   # Windows PowerShell
```

## 2. 一次性配置（10 分钟）

### 2.1 生成签名文件

在仓库根目录执行（把口令换成自己的，务必记牢，弄丢就无法覆盖安装升级）：

```bash
keytool -genkeypair -v -keystore release.jks -alias senzhi \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass 你的Keystore口令 -keypass 你的Key口令 \
  -dname "CN=Senzhi, OU=BJFU, O=Senzhi, L=Beijing, C=CN"
```

### 2.2 转成 base64 供 Secrets 使用

```bash
# macOS / Linux
base64 -w0 release.jks > release.jks.b64

# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Content release.jks.b64
```

> `release.jks` / `release.jks.b64` 都已被 `.gitignore` 忽略，**不要提交**。

### 2.3 在 GitHub 添加 Secrets

仓库 → **Settings → Secrets and variables → Actions → New repository secret**，逐个添加：

| Secret 名称 | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | `release.jks.b64` 的全部内容（一行） |
| `KEYSTORE_PASSWORD` | keystore 口令 |
| `KEY_ALIAS` | `senzhi` |
| `KEY_PASSWORD` | key 口令 |

### 2.4 启用工作流

提交 `.github/workflows/android-release.yml` 并 push 到 `main`。第一次构建约 3–6 分钟（含依赖缓存），之后 1–2 分钟。

## 3. 日常使用

- **发版**：`git push origin main` → Actions 里看 `Build & Release APK` → Releases 页出现 `v0.1.N`，APK 可直接下载。
- **手动构建**：Actions → `Build & Release APK` → `Run workflow`。
- **只改文档**：工作流配置了 `paths-ignore`（`**.md`、`docs/**`），不会触发构建。
- **重跑同一提交**：标签已存在时 Release 会被更新覆盖，不会产生重复版本。

## 4. 本地打正式包

把 `keystore.properties.example` 复制为 `keystore.properties` 并填好：

```properties
storeFile=release.jks
storePassword=你的Keystore口令
keyAlias=senzhi
keyPassword=你的Key口令
```

然后 `./gradlew :app:assembleRelease`，产物在 `app/build/outputs/apk/release/`。
没有 `keystore.properties` 也没有环境变量时，AGP 会产出 `app-release-unsigned.apk`（不可直接安装），调试用 `assembleDebug` 即可。

## 5. 常见问题

| 现象 | 原因与处理 |
| --- | --- |
| 构建报 `缺少仓库 Secret KEYSTORE_BASE64` | 还没加 Secrets，见 2.3 |
| `compileSdk 37` 下载失败 | Runner 上没有对应 SDK 平台，AGP 会尝试自动下载；失败时把 CI 的 JDK 提到 25 或给 `setup-java` 换版本重试 |
| 安装新包提示「应用未安装」 | 与已装包的签名不一致（换过 keystore），先卸载旧包再装 |
| Release 下载需要登录 | 私有仓库的附件需要登录；想让评审/同学直接下载，可启用工作流末尾「同步到演示服务器」步骤，或把仓库设为公开 |

## 6. 想换 CI 平台？

- **Gitee Go**：把 workflow 翻译成 `.workflow/*.yml`，Secrets 在 Gitee 仓库设置里配置，版本号同样用 `git rev-list --count HEAD`。
- **Jenkins / 自建 Runner**：保留 Gradle 里读环境变量的逻辑即可，只需在流水线中设置 `VERSION_CODE`、`VERSION_NAME` 和四个签名变量。
