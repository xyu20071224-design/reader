package com.linguareader.shared.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import org.json.JSONObject

/**
 * 更新检查网络层：GET GitHub `/releases/latest`。
 *
 * 与 TTS/AI 网络层同款实现（HttpURLConnection、Dispatchers.IO、Result 包裹），
 * 不引入任何新依赖。仅返回解析结果，是否算「有更新」由 [UpdatePolicy] 判断。
 */
class GitHubUpdateChecker(
    private val repo: String = "xyu20071224-design/reader",
    private val connectionFactory: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }
) {

    suspend fun checkLatest(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching { GitHubReleaseParser.parse(latestBody()) }
    }

    /**
     * Q2-c03：取最新 Release 里的资源包资产（`.lrpack`）。
     *
     * 与 [checkLatest] 同源同鉴权；**只在用户显式点击「从 GitHub 获取」时调用**，
     * 不做任何后台轮询 —— 离线优先的边界保持由用户动作守住。
     */
    suspend fun checkLatestPacks(): Result<List<GitHubReleaseParser.PackAsset>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = latestBody()
                val release = JSONObject(body)
                check(release.optString("tag_name").isNotBlank() && release.optJSONArray("assets") != null) {
                    "GitHub 资源目录结构无效"
                }
                GitHubReleaseParser.parsePackAssets(body)
            }
        }

    suspend fun releaseBody(): Result<String> = withContext(Dispatchers.IO) { runCatching { latestBody() } }

    private fun latestBody(): String {
        val endpoint = "https://api.github.com/repos/$repo/releases/latest"
        val connection = connectionFactory(endpoint)
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            // GitHub API 要求带 UA，缺省 UA 会被 403。
            connection.setRequestProperty("User-Agent", "LinguaReader")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("更新检查失败（HTTP ${connection.responseCode}）")
            }
            check(connection.url.protocol == "https" && connection.url.host == "api.github.com") {
                "更新元数据必须来自 GitHub HTTPS API"
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
