import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ---------------------------------------------------------------------------
// 版本号：优先级 = CI 注入的环境变量 > git 提交数 > 1
//   versionCode = git rev-list --count HEAD（单调递增，符合 Android 升级要求）
//   versionName = 0.1.<versionCode>
// 每次 push 到 main，CI 都会得到比上一次更大的版本号，无需手工改文件。
// ---------------------------------------------------------------------------
fun envOrNull(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

val gitCommitCount: Int? = runCatching {
    val process = ProcessBuilder("git", "rev-list", "--count", "HEAD")
        .directory(project.rootDir)
        .redirectErrorStream(true)
        .start()
    val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
    if (process.waitFor() == 0) text.toIntOrNull() else null
}.getOrNull()

val appVersionCode: Int = envOrNull("VERSION_CODE")?.toIntOrNull() ?: gitCommitCount ?: 1
val appVersionName: String = envOrNull("VERSION_NAME") ?: "0.1.$appVersionCode"

// ---------------------------------------------------------------------------
// 签名：CI 通过环境变量注入（密钥来自 GitHub Secrets）；
// 本地可通过根目录 keystore.properties 提供；两者都没有 → 产出未签名 release 包。
// ---------------------------------------------------------------------------
val keystoreProperties = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}

fun signingValue(envName: String, propertyName: String): String? =
    envOrNull(envName) ?: keystoreProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }

fun resolveRepoFile(path: String): File =
    File(path).takeIf { it.isAbsolute } ?: rootProject.file(path)

val releaseStoreFile = signingValue("KEYSTORE_FILE", "storeFile")?.let { resolveRepoFile(it) }
val releaseStorePassword = signingValue("KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("KEY_PASSWORD", "keyPassword")

val hasReleaseSigning = releaseStoreFile?.exists() == true &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null

android {
    namespace = "edu.bjfu.senzhi.android"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "edu.bjfu.senzhi.android"
        minSdk = 24
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            // 没有可用签名信息时保持 null，AGP 会产出 app-release-unsigned.apk。
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
