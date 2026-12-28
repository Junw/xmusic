package com.startips.xmusic.data.update

import android.content.Context
import androidx.compose.runtime.Immutable
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.core.util.DevicePermissionHelper
import com.startips.xmusic.core.util.DownloadRequest
import com.startips.xmusic.core.util.NativeDownloadHelper
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

@Immutable
data class UpdateCheckResult(
  val currentVersion: String = BuildConfig.VERSION_NAME,
  val latestVersion: String = "",
  val releaseNotes: String = "",
  val downloadUrl: String? = null,
  val expectedSha256: String? = null,
  val isDevRelease: Boolean = false,
  val hasUpdate: Boolean = false,
  val isChecking: Boolean = false,
  val isDownloading: Boolean = false,
  val downloadProgress: Float = 0f,
  val errorMessage: String? = null,
  val downloadedApkPath: String? = null,
)

/**
 * In-app version checker and APK downloader against the configured fork repository
 * (`BuildConfig.UPDATE_REPO`, Stable + Dev prerelease channels).
 */
class AppUpdateRepository(
  context: Context,
  private val downloadHelper: NativeDownloadHelper,
  private val permissionHelper: DevicePermissionHelper,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  private val appContext = context.applicationContext
  companion object {
    internal val UPDATE_REPO: String = BuildConfig.UPDATE_REPO
    internal val UPDATE_BRANCH: String = BuildConfig.UPDATE_BRANCH
    private val RAW_GITHUB_VERSION_JSON =
      "https://raw.githubusercontent.com/$UPDATE_REPO/$UPDATE_BRANCH/publish/version.json"
    private val JSDELIVR_VERSION_JSON =
      "https://cdn.jsdelivr.net/gh/$UPDATE_REPO@$UPDATE_BRANCH/publish/version.json"
    private val GITHUB_LATEST_RELEASE =
      "https://api.github.com/repos/$UPDATE_REPO/releases/latest"
    private val GITHUB_RELEASES_LIST =
      "https://api.github.com/repos/$UPDATE_REPO/releases?per_page=50"
    private val SEMVER_TAG_REGEX = Regex("""^\d+\.\d+""")
    private val SHA256_HEX_REGEX = Regex("""^[0-9a-fA-F]{64}$""")
    private val SHA256_LINE_REGEX = Regex("""\b([0-9a-fA-F]{64})\b""")
    private val USER_AGENT = "Xmusic/${BuildConfig.VERSION_NAME}"
    internal const val AUTO_CHECK_STALE_INTERVAL_MS = 6L * 60L * 60L * 1000L
    internal const val SHEET_OPEN_STALE_INTERVAL_MS = 5L * 60L * 1000L
    internal const val FAILURE_RETRY_COOLDOWN_MS = 60L * 1000L

    internal fun shouldSkipCheck(
      requestedChannel: String,
      activeCheckChannel: String?,
      lastCheckedChannel: String?,
      lastCheckedAtMs: Long,
      lastCheckSucceeded: Boolean,
      nowMs: Long,
      minIntervalMs: Long,
      failureCooldownMs: Long = FAILURE_RETRY_COOLDOWN_MS,
    ): Boolean {
      if (activeCheckChannel == requestedChannel) return true
      if (lastCheckedChannel != requestedChannel || lastCheckedAtMs <= 0L) return false
      val elapsed = (nowMs - lastCheckedAtMs).coerceAtLeast(0L)
      val effectiveWindow = if (lastCheckSucceeded) minIntervalMs else minOf(minIntervalMs, failureCooldownMs)
      return elapsed < effectiveWindow
    }

    /**
     * Compares semver strings (including optional `-dev.N` / `-alpha.N` suffix).
     * Returns >0 when `remote > current`, 0 when equal, <0 when `remote < current`.
     */
    internal fun compareVersions(remoteRaw: String, currentRaw: String): Int {
      val (rBase, rPre) = splitVersion(remoteRaw)
      val (cBase, cPre) = splitVersion(currentRaw)
      val rParts = rBase.split('.').map { it.toIntOrNull() ?: 0 }
      val cParts = cBase.split('.').map { it.toIntOrNull() ?: 0 }
      val len = maxOf(rParts.size, cParts.size)
      for (i in 0 until len) {
        val diff = rParts.getOrElse(i) { 0 } - cParts.getOrElse(i) { 0 }
        if (diff != 0) return diff
      }
      if (rPre == null && cPre == null) return 0
      if (rPre == null) return 1
      if (cPre == null) return -1
      val rNum = rPre.substringAfterLast('.', "").toIntOrNull()
      val cNum = cPre.substringAfterLast('.', "").toIntOrNull()
      val rTag = rPre.substringBeforeLast('.', rPre)
      val cTag = cPre.substringBeforeLast('.', cPre)
      return if (rTag == cTag && rNum != null && cNum != null) {
        rNum.compareTo(cNum)
      } else {
        rPre.compareTo(cPre)
      }
    }

    private fun splitVersion(raw: String): Pair<String, String?> {
      val trimmed = raw.trim().removePrefix("v").removePrefix("V")
      val dash = trimmed.indexOf('-')
      if (dash < 0) return trimmed to null
      val base = trimmed.substring(0, dash)
      val pre = trimmed.substring(dash + 1)
      // Local preview/debug/perf suffixes (e.g. `4.2.4-951786ce-perf` or `4.2.4-debug`) represent
      // builds of `base` itself, not an older prerelease of `base`.
      if (pre.equals("debug", ignoreCase = true) || pre.endsWith("-debug", ignoreCase = true) ||
        pre.equals("perf", ignoreCase = true) || pre.endsWith("-perf", ignoreCase = true)
      ) {
        return base to null
      }
      return base to pre
    }

    internal fun fallbackApkUrl(version: String): String {
      val cleanVer = version.trim().removePrefix("v").removePrefix("V")
      return "https://github.com/$UPDATE_REPO/releases/download/v$cleanVer/xmusic-v$cleanVer-arm64-v8a.apk"
    }

    internal fun extractExpectedSha256(
      assets: JSONArray?,
      selectedUrl: String?,
      releaseNotes: String,
    ): String? {
      if (assets != null && !selectedUrl.isNullOrBlank()) {
        for (i in 0 until assets.length()) {
          val asset = assets.optJSONObject(i) ?: continue
          if (asset.optString("browser_download_url", "") == selectedUrl) {
            val digest = asset.optString("digest", "").trim()
            if (digest.startsWith("sha256:", ignoreCase = true)) {
              val hash = digest.substringAfter(':').trim()
              if (SHA256_HEX_REGEX.matches(hash)) return hash.lowercase(Locale.ROOT)
            }
          }
        }
      }
      if (releaseNotes.isBlank()) return null
      val apkFileName = selectedUrl?.substringAfterLast('/')?.substringBefore('?').orEmpty()
      val lines = releaseNotes.lineSequence().toList()
      if (apkFileName.isNotBlank()) {
        val exactLine = lines.firstOrNull { line ->
          line.contains(apkFileName, ignoreCase = true) && SHA256_LINE_REGEX.containsMatchIn(line)
        }
        val exactHash = exactLine?.let { SHA256_LINE_REGEX.find(it)?.groupValues?.get(1) }
        if (exactHash != null) return exactHash.lowercase(Locale.ROOT)
      }
      val shaSectionIndex = lines.indexOfFirst { it.contains("SHA-256", ignoreCase = true) || it.contains("SHA256", ignoreCase = true) }
      if (shaSectionIndex >= 0) {
        val sectionHash = lines.drop(shaSectionIndex + 1)
          .take(8)
          .firstNotNullOfOrNull { line -> SHA256_LINE_REGEX.find(line)?.groupValues?.get(1) }
        if (sectionHash != null) return sectionHash.lowercase(Locale.ROOT)
      }
      return null
    }

    internal fun computeFileSha256Hex(file: File): String {
      val md = MessageDigest.getInstance("SHA-256")
      file.inputStream().use { input ->
        val buf = ByteArray(16 * 1024)
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          md.update(buf, 0, read)
        }
      }
      return md.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun pickHighestRelease(releases: JSONArray): JSONObject? {
      var bestRelease: JSONObject? = null
      var bestVersion = ""
      for (i in 0 until releases.length()) {
        val rel = releases.optJSONObject(i) ?: continue
        if (rel.optBoolean("draft", false)) continue
        val ver = rel.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
        if (ver.isBlank() || !SEMVER_TAG_REGEX.containsMatchIn(ver)) continue
        if (bestRelease == null || compareVersions(ver, bestVersion) > 0) {
          bestRelease = rel
          bestVersion = ver
        }
      }
      return bestRelease
    }

    internal fun selectApkDownloadUrl(assets: JSONArray?, supportedAbis: List<String>): String? {
      if (assets == null) return null
      val apkAssets = buildList {
        for (i in 0 until assets.length()) {
          val asset = assets.optJSONObject(i) ?: continue
          val name = asset.optString("name", "")
          val url = asset.optString("browser_download_url", "")
          if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
            add(name to url)
          }
        }
      }
      if (apkAssets.isEmpty()) return null
      val abisToTry = supportedAbis.ifEmpty { listOf("arm64-v8a") }
      for (abi in abisToTry) {
        val exact = apkAssets.firstOrNull { (name, _) -> name.contains(abi, ignoreCase = true) }
        if (exact != null) return exact.second
      }
      val knownAbiTokens = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
      val universal = apkAssets.firstOrNull { (name, _) ->
        name.contains("universal", ignoreCase = true) ||
          knownAbiTokens.none { token -> name.contains(token, ignoreCase = true) }
      }
      return universal?.second
    }
  }

  private val _state = MutableStateFlow(UpdateCheckResult())
  val state: StateFlow<UpdateCheckResult> = _state.asStateFlow()

  private val updateHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(8_000L, TimeUnit.MILLISECONDS)
      .readTimeout(8_000L, TimeUnit.MILLISECONDS)
      .build()
  }

  private val checkLock = Any()
  private var checkJob: Job? = null
  private var downloadJob: Job? = null
  private var checkSeq: Long = 0L
  private var activeCheckSeq: Long = 0L
  private var activeCheckShowsSpinner: Boolean = false
  private var activeCheckChannel: String? = null
  private var lastCheckedChannel: String? = null
  private var lastCheckedAtMs: Long = 0L
  private var lastCheckSucceeded: Boolean = false

  fun startCheckForUpdates(channel: String) {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    synchronized(checkLock) {
      val prev = checkJob
      val seq = ++checkSeq
      activeCheckSeq = seq
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = true
      checkJob = scope.launch {
        checkForUpdates(normalizedChannel, silent = false, requestSeq = seq)
      }
      prev?.cancel()
    }
  }

  /**
   * Runs a background or sheet-open update check unless the same channel is already being checked
   * or was checked recently within [minIntervalMs] (or [failureCooldownMs] after a failed check).
   */
  fun startCheckForUpdatesIfStale(
    channel: String,
    minIntervalMs: Long = AUTO_CHECK_STALE_INTERVAL_MS,
    failureCooldownMs: Long = FAILURE_RETRY_COOLDOWN_MS,
    silent: Boolean = true,
  ): Boolean {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    synchronized(checkLock) {
      val nowMs = System.currentTimeMillis()
      val inFlightChannel = if (checkJob?.isActive == true) activeCheckChannel else null
      if (
        shouldSkipCheck(
          requestedChannel = normalizedChannel,
          activeCheckChannel = inFlightChannel,
          lastCheckedChannel = lastCheckedChannel,
          lastCheckedAtMs = lastCheckedAtMs,
          lastCheckSucceeded = lastCheckSucceeded,
          nowMs = nowMs,
          minIntervalMs = minIntervalMs,
          failureCooldownMs = failureCooldownMs,
        )
      ) {
        return false
      }
      val prev = checkJob
      val seq = ++checkSeq
      activeCheckSeq = seq
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = !silent
      checkJob = scope.launch {
        checkForUpdates(normalizedChannel, silent = silent, requestSeq = seq)
      }
      prev?.cancel()
      return true
    }
  }

  fun startDownloadAndInstall() {
    if (_state.value.isDownloading || downloadJob?.isActive == true) return
    downloadJob = scope.launch {
      downloadAndInstallUpdate()
    }
  }

  suspend fun checkForUpdates(channel: String, silent: Boolean = false, requestSeq: Long? = null) {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    val seq = requestSeq ?: synchronized(checkLock) {
      val next = ++checkSeq
      activeCheckSeq = next
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = !silent
      next
    }
    if (!silent) {
      _state.update {
        it.copy(
          currentVersion = BuildConfig.VERSION_NAME,
          isChecking = true,
          errorMessage = null,
        )
      }
    }
    try {
      val result = withContext(Dispatchers.IO) {
        if (normalizedChannel == "dev") fetchDevRelease() else fetchStableRelease()
      }
      val isCurrent = synchronized(checkLock) {
        if (activeCheckSeq != seq) {
          false
        } else {
          lastCheckedChannel = normalizedChannel
          lastCheckedAtMs = System.currentTimeMillis()
          lastCheckSucceeded = true
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        }
      }
      if (!isCurrent) return
      _state.update { prev ->
        result.copy(
          isChecking = false,
          isDownloading = prev.isDownloading,
          downloadProgress = prev.downloadProgress,
          downloadedApkPath = prev.downloadedApkPath,
        )
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Update",
        "Checked updates (channel=$normalizedChannel, silent=$silent): current=${result.currentVersion}, latest=${result.latestVersion}, hasUpdate=${result.hasUpdate}",
      )
    } catch (ce: CancellationException) {
      val shouldClearChecking = synchronized(checkLock) {
        if (activeCheckSeq == seq) {
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        } else {
          !activeCheckShowsSpinner
        }
      }
      if (shouldClearChecking) {
        _state.update { it.copy(isChecking = false) }
      }
      throw ce
    } catch (e: Exception) {
      val isCurrent = synchronized(checkLock) {
        if (activeCheckSeq != seq) {
          false
        } else {
          lastCheckedChannel = normalizedChannel
          lastCheckedAtMs = System.currentTimeMillis()
          lastCheckSucceeded = false
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        }
      }
      if (!isCurrent) return
      appLogRepository?.log(
        LogLevel.WARN,
        LogCategory.DATA,
        "Update",
        "Update check failed (channel=$normalizedChannel, silent=$silent): ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      _state.update {
        if (!silent) {
          it.copy(isChecking = false, errorMessage = e.message ?: "Network error")
        } else if (it.isChecking) {
          it.copy(isChecking = false)
        } else {
          it
        }
      }
    }
  }

  suspend fun downloadAndInstallUpdate() {
    val cur = _state.value
    val url = cur.downloadUrl ?: return
    if (cur.isDownloading) return
    val outFile = File(appContext.cacheDir, "updates/Xmusic-update.apk").apply {
      parentFile?.mkdirs()
    }
    _state.update { it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null) }
    try {
      downloadHelper.downloadFile(
        request = DownloadRequest(
          jobId = 9001,
          fromUrl = url,
          toFile = outFile.absolutePath,
        ),
        onProgress = { progress ->
          if (progress.contentLength > 0L) {
            val pct = (progress.bytesWritten.toFloat() / progress.contentLength.toFloat()).coerceIn(0f, 1f)
            _state.update { it.copy(downloadProgress = pct) }
          }
        },
      )
      val expectedSha256 = cur.expectedSha256
      if (!expectedSha256.isNullOrBlank()) {
        val actualSha256 = withContext(Dispatchers.IO) { computeFileSha256Hex(outFile) }
        if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
          runCatching { outFile.delete() }
          error("APK SHA-256 verification failed (expected $expectedSha256, got $actualSha256)")
        }
      }
      _state.update {
        it.copy(
          isDownloading = false,
          downloadProgress = 1f,
          downloadedApkPath = outFile.absolutePath,
        )
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Update",
        "Downloaded update APK v${cur.latestVersion} (${AppLogRepository.formatByteSize(outFile.length())})",
      )
      permissionHelper.installApk(outFile.absolutePath)
    } catch (ce: CancellationException) {
      _state.update { it.copy(isDownloading = false) }
      throw ce
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Update",
        "Update APK download failed (v${cur.latestVersion}): ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      _state.update {
        it.copy(
          isDownloading = false,
          errorMessage = e.message ?: "Download failed",
        )
      }
    }
  }

  private sealed interface HttpJsonResult {
    data class Ok(val json: JSONObject) : HttpJsonResult
    data object NotFound : HttpJsonResult
    data class Failed(val error: Throwable) : HttpJsonResult
  }

  private sealed interface HttpJsonArrayResult {
    data class Ok(val array: JSONArray) : HttpJsonArrayResult
    data object NotFound : HttpJsonArrayResult
    data class Failed(val error: Throwable) : HttpJsonArrayResult
  }

  private fun fetchStableRelease(): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    when (val ghRes = fetchJsonResult(GITHUB_LATEST_RELEASE, bustCache = false)) {
      is HttpJsonResult.Ok -> {
        val gh = ghRes.json
        if (gh.optString("tag_name").isNotBlank()) {
          val ver = gh.optString("tag_name").trim().removePrefix("v").removePrefix("V")
          val desc = gh.optString("body", "")
          val assets = gh.optJSONArray("assets")
          val apkUrl = selectApkDownloadUrl(assets, abis) ?: fallbackApkUrl(ver)
          val expectedSha = extractExpectedSha256(assets, apkUrl, desc)
          return UpdateCheckResult(
            currentVersion = BuildConfig.VERSION_NAME,
            latestVersion = ver,
            releaseNotes = desc,
            downloadUrl = apkUrl,
            expectedSha256 = expectedSha,
            isDevRelease = false,
            hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
          )
        }
      }
      HttpJsonResult.NotFound -> {
        // Fork repository has not published a stable GitHub Release yet; do not fabricate
        // a non-existent APK download link from publish/version.json.
        return UpdateCheckResult(
          currentVersion = BuildConfig.VERSION_NAME,
          latestVersion = "",
          releaseNotes = "当前仓库（$UPDATE_REPO）暂未发布正式版本。",
          downloadUrl = null,
          isDevRelease = false,
          hasUpdate = false,
        )
      }
      is HttpJsonResult.Failed -> Unit
    }
    val jsonManifest = runCatching { fetchJson(RAW_GITHUB_VERSION_JSON, bustCache = true) }.getOrNull()
      ?: fetchJson(JSDELIVR_VERSION_JSON, bustCache = true)
    val ver = jsonManifest.optString("version", "").trim().removePrefix("v").removePrefix("V")
    val desc = jsonManifest.optString("desc", "")
    val manifestSha = jsonManifest.optString("sha256", "").trim().takeIf { SHA256_HEX_REGEX.matches(it) }?.lowercase(Locale.ROOT)
    val hasUpdate = ver.isNotBlank() && compareVersions(ver, BuildConfig.VERSION_NAME) > 0
    return UpdateCheckResult(
      currentVersion = BuildConfig.VERSION_NAME,
      latestVersion = ver,
      releaseNotes = desc,
      downloadUrl = if (hasUpdate) fallbackApkUrl(ver) else null,
      expectedSha256 = manifestSha,
      isDevRelease = false,
      hasUpdate = hasUpdate,
    )
  }

  private fun fetchDevRelease(): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    when (val listRes = fetchJsonArrayResult(GITHUB_RELEASES_LIST)) {
      is HttpJsonArrayResult.Ok -> {
        val rel = pickHighestRelease(listRes.array)
        if (rel != null) {
          val ver = rel.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
          val desc = rel.optString("body", "")
          val assets = rel.optJSONArray("assets")
          val apkUrl = selectApkDownloadUrl(assets, abis) ?: fallbackApkUrl(ver)
          val expectedSha = extractExpectedSha256(assets, apkUrl, desc)
          return UpdateCheckResult(
            currentVersion = BuildConfig.VERSION_NAME,
            latestVersion = ver,
            releaseNotes = desc,
            downloadUrl = apkUrl,
            expectedSha256 = expectedSha,
            isDevRelease = rel.optBoolean("prerelease", false) || ver.contains("-"),
            hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
          )
        }
        return UpdateCheckResult(
          currentVersion = BuildConfig.VERSION_NAME,
          latestVersion = "",
          releaseNotes = "当前仓库（$UPDATE_REPO）暂未发布开发版或正式版。",
          downloadUrl = null,
          isDevRelease = true,
          hasUpdate = false,
        )
      }
      HttpJsonArrayResult.NotFound -> {
        return UpdateCheckResult(
          currentVersion = BuildConfig.VERSION_NAME,
          latestVersion = "",
          releaseNotes = "当前仓库（$UPDATE_REPO）暂未发布开发版或正式版。",
          downloadUrl = null,
          isDevRelease = true,
          hasUpdate = false,
        )
      }
      is HttpJsonArrayResult.Failed -> return fetchStableRelease()
    }
  }

  private fun fetchJsonResult(url: String, bustCache: Boolean = true): HttpJsonResult {
    return try {
      val targetUrl = if (bustCache) {
        val sep = if ('?' in url) '&' else '?'
        "$url${sep}t=${System.currentTimeMillis()}"
      } else {
        url
      }
      val req = Request.Builder()
        .url(targetUrl)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/vnd.github+json")
        .header("Cache-Control", "no-cache, no-store, max-age=0")
        .header("Pragma", "no-cache")
        .get()
        .build()
      updateHttpClient.newCall(req).execute().use { resp ->
        when {
          resp.code == 404 -> HttpJsonResult.NotFound
          !resp.isSuccessful -> HttpJsonResult.Failed(IllegalStateException("HTTP ${resp.code}"))
          else -> HttpJsonResult.Ok(JSONObject(resp.body?.string().orEmpty()))
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      HttpJsonResult.Failed(e)
    }
  }

  private fun fetchJsonArrayResult(url: String): HttpJsonArrayResult {
    return try {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/vnd.github+json")
        .header("Cache-Control", "no-cache, no-store, max-age=0")
        .header("Pragma", "no-cache")
        .get()
        .build()
      updateHttpClient.newCall(req).execute().use { resp ->
        when {
          resp.code == 404 -> HttpJsonArrayResult.NotFound
          !resp.isSuccessful -> HttpJsonArrayResult.Failed(IllegalStateException("HTTP ${resp.code}"))
          else -> HttpJsonArrayResult.Ok(JSONArray(resp.body?.string().orEmpty()))
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      HttpJsonArrayResult.Failed(e)
    }
  }

  private fun fetchJson(url: String, bustCache: Boolean = true): JSONObject {
    val targetUrl = if (bustCache) {
      val sep = if ('?' in url) '&' else '?'
      "$url${sep}t=${System.currentTimeMillis()}"
    } else {
      url
    }
    val req = Request.Builder()
      .url(targetUrl)
      .header("User-Agent", USER_AGENT)
      .header("Accept", "application/json")
      .header("Cache-Control", "no-cache, no-store, max-age=0")
      .header("Pragma", "no-cache")
      .get()
      .build()
    return updateHttpClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) error("HTTP ${resp.code}")
      JSONObject(resp.body?.string().orEmpty())
    }
  }
}
