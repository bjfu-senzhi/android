package edu.bjfu.senzhi.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import edu.bjfu.senzhi.android.bridge.SenzhiAndroidBridge
import edu.bjfu.senzhi.android.config.ServerConfig
import edu.bjfu.senzhi.android.ui.theme.SenzhiTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_SERVER_SETTINGS = "edu.bjfu.senzhi.android.ACTION_SERVER_SETTINGS"
    }

    private var webView: WebView? = null
    private var lastBackPressedAt: Long = 0L

    // UI reactive states
    private var currentUrlState by mutableStateOf("")
    private var loadProgressState by mutableIntStateOf(0)
    private var pageErrorState by mutableStateOf<String?>(null)
    private var showSettingsDialogState by mutableStateOf(false)

    // File chooser & camera capture state
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingFileChooserParams: WebChromeClient.FileChooserParams? = null
    private var pendingCameraPhotoFile: File? = null
    private var pendingCameraPhotoUri: Uri? = null

    // Runtime location permission callbacks (HTML5 Geolocation & JS Bridge)
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private var pendingBridgeLocationLatch: CountDownLatch? = null
    private val pendingBridgeLocationGranted = AtomicBoolean(false)

    private lateinit var androidBridge: SenzhiAndroidBridge

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true

        pendingGeoCallback?.let { cb ->
            val origin = pendingGeoOrigin.orEmpty()
            cb.invoke(origin, granted, false)
            pendingGeoCallback = null
            pendingGeoOrigin = null
        }

        pendingBridgeLocationGranted.set(granted)
        pendingBridgeLocationLatch?.countDown()
        pendingBridgeLocationLatch = null
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { cameraGranted ->
        val params = pendingFileChooserParams
        pendingFileChooserParams = null
        if (filePathCallback != null) {
            launchNativeFileChooser(params, allowCamera = cameraGranted)
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null

        if (callback == null) {
            clearPendingCameraTemp()
            return@registerForActivityResult
        }

        val uris: Array<Uri>? = if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            when {
                data?.clipData != null -> {
                    val clip = data.clipData!!
                    Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
                }

                data?.data != null -> arrayOf(data.data!!)

                pendingCameraPhotoUri != null && (pendingCameraPhotoFile?.length() ?: 0L) > 0L -> {
                    arrayOf(pendingCameraPhotoUri!!)
                }

                else -> null
            }
        } else {
            null
        }

        if (uris == null) {
            clearPendingCameraTemp()
        } else {
            pendingCameraPhotoUri = null
            pendingCameraPhotoFile = null
        }
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE)
        )

        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        currentUrlState = ServerConfig.getMobileUrl(this)
        if (intent?.action == ACTION_SERVER_SETTINGS) {
            showSettingsDialogState = true
        }

        androidBridge = SenzhiAndroidBridge(
            context = applicationContext,
            requestLocationPermissionSync = { requestLocationPermissionBlocking() },
            onOpenServerSettings = { showSettingsDialogState = true }
        )

        setContent {
            SenzhiTheme {
                SenzhiContainerScreen(
                    url = currentUrlState,
                    progress = loadProgressState,
                    errorMessage = pageErrorState,
                    showSettingsDialog = showSettingsDialogState,
                    onWebViewCreated = { created ->
                        webView = created
                        configureWebView(created)
                        created.loadUrl(currentUrlState)
                    },
                    onRetry = {
                        pageErrorState = null
                        val target = webView
                        if (target != null) {
                            if (target.url.isNullOrBlank() || target.url == "about:blank") {
                                target.loadUrl(currentUrlState)
                            } else {
                                target.reload()
                            }
                        }
                    },
                    onOpenSettings = { showSettingsDialogState = true },
                    onDismissSettings = { showSettingsDialogState = false },
                    onSaveServerUrl = { newRawUrl ->
                        val saved = ServerConfig.saveMobileUrl(this, newRawUrl)
                        currentUrlState = saved
                        pageErrorState = null
                        showSettingsDialogState = false
                        webView?.loadUrl(saved)
                    },
                    onBackPressed = { handleBackNavigation() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_SERVER_SETTINGS) {
            showSettingsDialogState = true
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        clearPendingCameraTemp()
        pendingBridgeLocationLatch?.countDown()
        pendingBridgeLocationLatch = null

        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.removeJavascriptInterface("AndroidBridge")
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun handleBackNavigation() {
        val currentWebView = webView
        if (currentWebView != null && currentWebView.canGoBack()) {
            currentWebView.goBack()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackPressedAt <= 2_000L) {
            finish()
        } else {
            lastBackPressedAt = now
            Toast.makeText(this, "再按一次退出森知", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestLocationPermissionBlocking(): Boolean {
        if (hasLocationPermission()) return true

        val latch = CountDownLatch(1)
        pendingBridgeLocationGranted.set(false)
        pendingBridgeLocationLatch = latch

        runOnUiThread {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }

        val completed = runCatching { latch.await(20, TimeUnit.SECONDS) }.getOrDefault(false)
        return completed && pendingBridgeLocationGranted.get()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(target: WebView) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(target, true)

        target.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = "$userAgentString SenzhiAndroidApp/0.1.1"
        }

        target.addJavascriptInterface(androidBridge, "AndroidBridge")

        target.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase()
                if (scheme == "http" || scheme == "https" || scheme == "about") {
                    return false
                }
                return runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                }.getOrDefault(true)
            }

            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                super.onPageStarted(view, url, favicon)
                pageErrorState = null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    val desc = error?.description?.toString().orEmpty()
                    pageErrorState = desc.ifBlank { "无法连接到森知服务，请检查网络或服务地址" }
                }
            }
        }

        target.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                loadProgressState = newProgress
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (callback == null) return
                if (hasLocationPermission()) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCallback = callback
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false

                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val acceptsImage = acceptsImages(fileChooserParams)
                if (acceptsImage && !hasCameraPermission()) {
                    pendingFileChooserParams = fileChooserParams
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    return true
                }

                launchNativeFileChooser(
                    params = fileChooserParams,
                    allowCamera = acceptsImage && hasCameraPermission()
                )
                return true
            }
        }
    }

    private fun acceptsImages(params: WebChromeClient.FileChooserParams?): Boolean {
        val types = params?.acceptTypes?.filter { it.isNotBlank() }.orEmpty()
        if (types.isEmpty()) return true
        return types.any { raw ->
            val lower = raw.lowercase()
            lower.contains("image") ||
                lower == "*/*" ||
                lower == ".jpg" ||
                lower == ".jpeg" ||
                lower == ".png" ||
                lower == ".webp"
        }
    }

    private fun launchNativeFileChooser(
        params: WebChromeClient.FileChooserParams?,
        allowCamera: Boolean
    ) {
        val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            val rawTypes = params?.acceptTypes
                ?.flatMap { it.split(",") }
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

            val mimeTypes = rawTypes.mapNotNull { token ->
                when {
                    token.contains("/") -> token
                    token.equals(".jpg", true) || token.equals(".jpeg", true) -> "image/jpeg"
                    token.equals(".png", true) -> "image/png"
                    token.equals(".gif", true) -> "image/gif"
                    token.equals(".webp", true) -> "image/webp"
                    token.equals(".mp3", true) -> "audio/mpeg"
                    token.equals(".wav", true) -> "audio/wav"
                    token.equals(".pdf", true) -> "application/pdf"
                    else -> null
                }
            }.distinct()

            type = if (mimeTypes.size == 1) mimeTypes.first() else "*/*"
            if (mimeTypes.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
            if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        val initialIntents = mutableListOf<Intent>()
        if (allowCamera) {
            createCameraCaptureIntent()?.let { initialIntents.add(it) }
        }

        val chooser = Intent.createChooser(contentIntent, "选择文件或拍照上传").apply {
            if (initialIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, initialIntents.toTypedArray())
            }
        }

        runCatching {
            fileChooserLauncher.launch(chooser)
        }.onFailure {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
            clearPendingCameraTemp()
        }
    }

    private fun createCameraCaptureIntent(): Intent? {
        return runCatching {
            val cameraDir = File(cacheDir, "camera").apply { mkdirs() }
            val photoFile = File(cameraDir, "senzhi_${System.currentTimeMillis()}.jpg")
            val photoUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                photoFile
            )
            pendingCameraPhotoFile = photoFile
            pendingCameraPhotoUri = photoUri
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }

    private fun clearPendingCameraTemp() {
        runCatching { pendingCameraPhotoFile?.delete() }
        pendingCameraPhotoFile = null
        pendingCameraPhotoUri = null
    }
}

@Composable
private fun SenzhiContainerScreen(
    url: String,
    progress: Int,
    errorMessage: String?,
    showSettingsDialog: Boolean,
    onWebViewCreated: (WebView) -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissSettings: () -> Unit,
    onSaveServerUrl: (String) -> Unit,
    onBackPressed: () -> Unit
) {
    BackHandler(enabled = !showSettingsDialog, onBack = onBackPressed)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        onWebViewCreated(this)
                    }
                }
            )

            if (progress in 1..99 && errorMessage == null) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primaryContainer
                )
            }

            if (errorMessage != null) {
                ErrorOverlay(
                    url = url,
                    errorMessage = errorMessage,
                    onRetry = onRetry,
                    onOpenSettings = onOpenSettings
                )
            }
        }
    }

    if (showSettingsDialog) {
        ServerSettingsDialog(
            currentUrl = url,
            onDismiss = onDismissSettings,
            onSave = onSaveServerUrl
        )
    }
}

@Composable
private fun ErrorOverlay(
    url: String,
    errorMessage: String,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "暂未连接到森知服务",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "当前地址：$url",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "原因：$errorMessage",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = "提示：模拟器默认通过 10.0.2.2 访问本机服务（前端开发请使用 npm run dev -- --host）；真机请切换为电脑局域网 IP。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("切换地址")
                    }
                    Button(
                        onClick = onRetry,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("重新加载")
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerSettingsDialog(
    currentUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var inputUrl by remember(currentUrl) { mutableStateOf(currentUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "森知服务地址配置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "点选预设环境，或输入局域网地址（自动补全 /#/m）：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ServerConfig.PRESETS.forEach { preset ->
                    val selected = inputUrl.trim() == preset.url
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { inputUrl = preset.url },
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = preset.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = preset.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = { inputUrl = it },
                    label = { Text("移动端 H5 地址") },
                    placeholder = { Text("http://192.168.x.x:5173/#/m") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(inputUrl) }) {
                Text("保存并加载")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
