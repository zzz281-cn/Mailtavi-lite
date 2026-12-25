package com.zmail.feature.settings

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.storage.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal const val DEFAULT_GITHUB_RELEASES_API =
    "https://api.github.com/repos/zzz281-cn/Mailtavi-lite/releases/latest"

internal data class Release(
    val code: Long?,
    val name: String,
    val url: String,
    val digest: String?,
    val notes: String,
    val sha256Url: String? = null
)

internal object UpdatePolicy {
    fun https(value: String): String {
        val url = value.trim().toHttpUrlOrNull()
        require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.fragment == null) { "请输入不含账号、密码和片段的 HTTPS 地址" }
        return url.toString()
    }

    fun resolveRedirect(currentUrl: String, location: String?): String {
        val raw = location?.trim().orEmpty()
        require(raw.isNotEmpty()) { "更新服务器重定向缺少目标地址" }
        val base = https(currentUrl).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("当前更新地址无效")
        val target = base.resolve(raw)
            ?: throw IllegalArgumentException("重定向目标地址无效")
        return https(target.toString())
    }

    fun parse(raw: String, packageName: String): Release {
        val data = Json.parseToJsonElement(raw).jsonObject
        if (data.containsKey("tag_name") && data.containsKey("assets")) {
            return parseGitHubRelease(raw)
        }
        fun field(key: String) = data[key]?.jsonPrimitive?.content.orEmpty().trim()
        require(field("packageName") == packageName) { "更新源与当前应用不匹配" }
        val code = field("versionCode").toLongOrNull()
        val name = field("versionName")
        require(code != null && code > 0 && name.length in 1..60) { "版本信息无效" }
        val hash = field("sha256").lowercase()
        require(hash.matches(Regex("[0-9a-f]{64}"))) { "缺少有效的 APK 校验值" }
        return Release(code, name, https(field("apkUrl")), hash, field("notes").take(2000))
    }

    fun parseGitHubRelease(raw: String): Release {
        val data = Json.parseToJsonElement(raw).jsonObject
        val draft = data["draft"]?.jsonPrimitive?.booleanOrNull == true
        val prerelease = data["prerelease"]?.jsonPrimitive?.booleanOrNull == true
        require(!draft && !prerelease) { "暂无新的正式发布版本" }
        val tag = data["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = tag.removePrefix("v").removePrefix("V").ifBlank { tag }
        require(name.length in 1..60) { "GitHub 发布标签无效" }
        val assets = data["assets"]?.jsonArray.orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }
        val apkAssets = assets.filter {
            it["name"]?.jsonPrimitive?.contentOrNull.orEmpty().endsWith(".apk", ignoreCase = true)
        }
        val apk = apkAssets.firstOrNull {
            it["name"]?.jsonPrimitive?.contentOrNull.orEmpty().contains("Mailtavi-lite", ignoreCase = true)
        } ?: apkAssets.firstOrNull()
            ?: throw IllegalArgumentException("此发布版本未包含 APK 安装包")
        val apkName = apk["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val apkUrl = https(apk["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val rawDigest = apk["digest"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().lowercase()
        val digest = rawDigest.removePrefix("sha256:")
            .takeIf { rawDigest.startsWith("sha256:") && it.matches(Regex("[0-9a-f]{64}")) }
        val sha256AssetUrl = assets.firstOrNull {
            it["name"]?.jsonPrimitive?.contentOrNull.equals("$apkName.sha256", ignoreCase = true)
        }?.get("browser_download_url")?.jsonPrimitive?.contentOrNull?.let { https(it) }
        val notes = data["body"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(2000)
        return Release(code = null, name = name, url = apkUrl, digest = digest, notes = notes, sha256Url = sha256AssetUrl)
    }

    fun compareVersions(candidate: String, installed: String): Int? {
        fun parseNums(v: String): List<Int>? {
            val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
            if (clean.isEmpty()) return null
            val parts = clean.split('.')
            val nums = parts.map { it.toIntOrNull() ?: return null }
            return nums.takeIf { it.isNotEmpty() }
        }
        val a = parseNums(candidate) ?: return null
        val b = parseNums(installed) ?: return null
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val ai = a.getOrElse(i) { 0 }
            val bi = b.getOrElse(i) { 0 }
            if (ai != bi) return ai.compareTo(bi)
        }
        return 0
    }

    fun isNewer(release: Release, installedCode: Long, installedName: String): Boolean {
        if (release.code != null) return release.code > installedCode
        val cmp = compareVersions(release.name, installedName)
        return cmp == null || cmp > 0
    }

    fun parseSha256Text(raw: String): String? {
        val token = raw.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
        return token.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
    }

    fun validate(installed: Long, candidate: Long, samePackage: Boolean, sameSigner: Boolean, expected: Long?) {
        require(samePackage) { "安装包不属于当前应用" }
        require(sameSigner) { "安装包签名与当前版本不一致" }
        require(expected == null || expected == candidate) { "安装包版本与更新说明不一致" }
        require(candidate > installed) { if (candidate == installed) "已安装相同版本，无需升级" else "所选版本较低，不能降级" }
    }
}

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data class Busy(val message: String) : UpdateState
    data class Notice(val message: String) : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Ready(val name: String, val code: Long, val file: File) : UpdateState
}

@Suppress("DEPRECATION")
private fun PackageInfo.signers() =
    (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures)?.toSet().orEmpty()

@HiltViewModel
internal class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: AppPreferences
) : ViewModel() {
    private val pm = context.packageManager
    @Suppress("DEPRECATION")
    private val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    private val installed = pm.getPackageInfo(context.packageName, flags)
    val versionCode = PackageInfoCompat.getLongVersionCode(installed)
    val versionName = installed.versionName ?: versionCode.toString()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()

    fun reset() {
        if (_state.value !is UpdateState.Busy) _state.value = UpdateState.Idle
    }

    private fun runUpdate(label: String, operation: suspend () -> UpdateState) {
        if (_state.value is UpdateState.Busy) return
        _state.value = UpdateState.Busy(label)
        viewModelScope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) { operation() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                UpdateState.Notice(e.message ?: "更新信息无效")
            } catch (_: Exception) {
                UpdateState.Notice("无法完成操作，请检查网络、文件和可用存储空间后重试")
            }
        }
    }

    private suspend fun <T> request(address: String, read: suspend (InputStream) -> T): T {
        val proxy = ProxyTemplateResolver.resolveProxyUrl("", null, emptyList(), preferences.snapshot().globalProxyUrl)
        val client = RoutedOkHttpFactory.getOrCreate(proxy).newBuilder()
            .followRedirects(false).followSslRedirects(false).callTimeout(120, TimeUnit.SECONDS).build()
        var current = UpdatePolicy.https(address)
        for (hop in 0..5) {
            val builder = Request.Builder().url(current)
            if (current.toHttpUrlOrNull()?.host.equals("api.github.com", ignoreCase = true)) {
                builder.header("Accept", "application/vnd.github+json")
            }
            client.newCall(builder.build()).execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    require(hop < 5) { "重定向次数过多，请稍后重试" }
                    current = UpdatePolicy.resolveRedirect(current, response.header("Location"))
                } else {
                    require(response.code == 200) { "更新服务器返回 HTTP ${response.code}" }
                    return read(requireNotNull(response.body).byteStream())
                }
            }
        }
        throw IllegalArgumentException("重定向次数过多，请稍后重试")
    }

    fun check(feed: String) = runUpdate("正在检查版本…") {
        val target = feed.trim().ifBlank { DEFAULT_GITHUB_RELEASES_API }
        val release = request(target) { input ->
            val output = java.io.ByteArrayOutputStream()
            copyBounded(input, output, 256 * 1024)
            val raw = output.toString("UTF-8")
            try {
                UpdatePolicy.parse(raw, context.packageName)
            } catch (_: kotlinx.serialization.SerializationException) {
                throw IllegalArgumentException("无法解析更新源，请检查 JSON 格式")
            }
        }
        if (UpdatePolicy.isNewer(release, versionCode, versionName)) UpdateState.Available(release)
        else UpdateState.Notice("当前已是最新版本（$versionName）")
    }

    fun download(release: Release) = runUpdate("正在下载并校验安装包…") {
        val resolvedDigest = release.digest ?: release.sha256Url?.let { shaUrl ->
            runCatching {
                request(shaUrl) { input ->
                    val output = java.io.ByteArrayOutputStream()
                    copyBounded(input, output, 4 * 1024)
                    UpdatePolicy.parseSha256Text(output.toString("UTF-8"))
                }
            }.getOrNull()
        }
        val effective = if (resolvedDigest != null && resolvedDigest != release.digest) {
            release.copy(digest = resolvedDigest)
        } else {
            release
        }
        request(effective.url) { inspect(it, effective) }
    }

    fun openLocal(uri: Uri) = runUpdate("正在校验安装包…") {
        requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取安装包" }.use { inspect(it, null) }
    }

    private suspend fun inspect(input: InputStream, expected: Release?): UpdateState.Ready {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("zmail-") && it.extension == "apk" }
            ?.forEach { it.delete() }
        val file = File.createTempFile("zmail-", ".apk", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.outputStream().use { out ->
                copyBounded(java.security.DigestInputStream(input, digest), out, 128 * 1024 * 1024)
            }
            if (expected?.digest != null) {
                require(digest.digest().joinToString("") { "%02x".format(it) } == expected.digest) {
                    "安装包校验失败，请重新下载"
                }
            }
            val apk = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags)) { "无法识别此 APK 或签名无效" }
            val code = PackageInfoCompat.getLongVersionCode(apk)
            val signers = installed.signers()
            UpdatePolicy.validate(versionCode, code, apk.packageName == installed.packageName,
                signers.isNotEmpty() && signers == apk.signers(), expected?.code)
            return UpdateState.Ready(apk.versionName ?: code.toString(), code, file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private suspend fun copyBounded(input: InputStream, output: java.io.OutputStream, limit: Int) {
        val buffer = ByteArray(16384)
        var size = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            size += count
            require(size <= limit) { "文件超过大小限制" }
            output.write(buffer, 0, count)
        }
    }
}
