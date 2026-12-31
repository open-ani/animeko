/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import groovy.json.JsonSlurper
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.delay
import org.gradle.api.GradleException
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 上传 release 资产用的 HTTP 客户端配置.
 *
 * 不装 [HttpTimeout] 时 OkHttp 的连接, 读, 写超时都是 10 秒, 上传几百 MB 的发布包时经常报
 * `SocketTimeoutException: Socket timeout has expired`, 而 GitHub 往往已经收下了文件.
 */
internal fun HttpClientConfig<*>.configureReleaseUploadClient() {
    expectSuccess = true
    install(HttpTimeout) {
        connectTimeoutMillis = 30.seconds.inWholeMilliseconds
        // 两次读写之间允许的最长间隔. 收完大文件后 GitHub 要处理一会才响应.
        socketTimeoutMillis = 5.minutes.inWholeMilliseconds
        // 整个请求的上限, 按最大的资产 (约 450 MB) 留足余量.
        requestTimeoutMillis = 60.minutes.inWholeMilliseconds
    }
}

internal fun createReleaseUploadHttpClient(): HttpClient = HttpClient(OkHttp) {
    configureReleaseUploadClient()
}

/** GitHub release 资产列表里的一项, 只取用得到的字段. */
internal data class GitHubReleaseAsset(
    val id: Long,
    val name: String,
    /** 上传完成的是 `uploaded`; 上传中断留下的是 `starter` 或 `open`. */
    val state: String,
    val size: Long,
    /** 形如 `sha256:<hex>`. GitHub 2025 年 6 月起才为资产计算摘要, 更早上传的资产没有. */
    val digest: String?,
)

internal fun parseGitHubReleaseAssets(json: String): List<GitHubReleaseAsset> =
    (JsonSlurper().parseText(json) as List<*>).map { item ->
        val asset = item as Map<*, *>
        GitHubReleaseAsset(
            id = (asset["id"] as Number).toLong(),
            name = asset["name"] as String,
            state = asset["state"] as String,
            size = (asset["size"] as Number).toLong(),
            digest = asset["digest"] as String?,
        )
    }

/**
 * 把文件上传为 GitHub release 的资产, 能从上传超时等失败中恢复.
 *
 * GitHub 常常在上传请求超时或断开后照样存下了资产, 所以上传失败 (IO 错误, 超时, 5xx) 后先查 release 的资产列表:
 * 已经完整存下 (状态为 `uploaded`, 大小和摘要与本地文件一致) 就算上传成功; 只存了一部分就删掉再传.
 *
 * 上传返回 422 (同名资产已存在, 通常是重跑了 workflow) 时做同样的检查: 一致才跳过, 不一致就删掉重传,
 * 不会留下截断的文件, 也不会让 GitHub 上的资产和这次上传的 `.sha1`, S3 副本对不上.
 *
 * 最多上传 [maxAttempts] 次.
 */
internal class GitHubReleaseAssetUploader(
    private val client: HttpClient,
    private val repository: String,
    private val releaseId: String,
    private val token: String,
    private val log: (String) -> Unit,
    private val maxAttempts: Int = 3,
    /** 第 n 次上传失败后, 等多久再查资产列表或重传. GitHub 可能还在处理刚收完的文件. */
    private val retryDelay: (failedAttempt: Int) -> Duration = { 15.seconds * it },
) {
    suspend fun upload(file: File, name: String, contentType: ContentType) {
        val local = LocalAssetFile(file)
        var lastFailure: Exception? = null
        for (attempt in 1..maxAttempts) {
            val failure = try {
                postAsset(file, name, contentType)
                log("Uploaded release asset '$name' (${local.size} bytes).")
                return
            } catch (e: Exception) {
                if (!e.isAlreadyExists() && !e.isRetryable()) throw e
                e
            }
            lastFailure = failure
            val alreadyExists = failure.isAlreadyExists()

            if (alreadyExists) {
                log("GitHub answered 422 for '$name': an asset with this name already exists. Comparing it with the local file.")
            } else {
                val wait = retryDelay(attempt)
                log("Attempt $attempt/$maxAttempts to upload '$name' failed: $failure")
                log("GitHub may have stored the asset anyway. Checking the release's assets in $wait.")
                delay(wait)
            }

            val existing = try {
                findAsset(name)
            } catch (e: Exception) {
                if (!e.isRetryable()) {
                    e.addSuppressed(failure)
                    throw e
                }
                log("Could not list the release's assets: $e")
                failure.addSuppressed(e)
                continue
            }

            if (existing == null) {
                if (alreadyExists) {
                    log("The release's asset list has no asset named '$name' despite the 422.")
                    if (attempt < maxAttempts) delay(retryDelay(attempt))
                } else {
                    log("The release has no asset named '$name'. Uploading again.")
                }
                continue
            }

            val mismatch = local.mismatch(existing)
            if (mismatch == null) {
                if (alreadyExists) {
                    log("Asset '$name' already exists on GitHub with ${local.matchDescription(existing)}. Skipping the upload.")
                } else {
                    log("GitHub stored '$name' completely despite the error (${local.matchDescription(existing)}). Treating the upload as successful.")
                }
                return
            }

            log("Asset '$name' (id ${existing.id}) on GitHub does not match the local file: $mismatch. Deleting it and uploading again.")
            try {
                deleteAsset(existing.id)
            } catch (e: Exception) {
                if (!e.isRetryable()) {
                    e.addSuppressed(failure)
                    throw e
                }
                log("Could not delete asset ${existing.id}: $e")
                failure.addSuppressed(e)
            }
        }
        throw GradleException("Failed to upload release asset '$name' after $maxAttempts attempts.", lastFailure)
    }

    private suspend fun postAsset(file: File, name: String, contentType: ContentType) {
        client.post("https://uploads.github.com/repos/$repository/releases/$releaseId/assets") {
            githubHeaders()
            parameter("name", name)
            contentType(contentType)
            setBody(
                object : OutgoingContent.ReadChannelContent() {
                    override val contentType: ContentType
                        get() = contentType

                    override val contentLength: Long
                        get() = file.length()

                    override fun readFrom(): ByteReadChannel = file.readChannel()
                },
            )
        }
    }

    private suspend fun findAsset(name: String): GitHubReleaseAsset? {
        // 一个 release 最多 1000 个资产, 每页 100 个.
        for (page in 1..10) {
            val assets = parseGitHubReleaseAssets(
                client.get("https://api.github.com/repos/$repository/releases/$releaseId/assets") {
                    githubHeaders()
                    parameter("per_page", ASSETS_PER_PAGE)
                    parameter("page", page)
                }.bodyAsText(),
            )
            assets.firstOrNull { it.name == name }?.let { return it }
            if (assets.size < ASSETS_PER_PAGE) return null
        }
        return null
    }

    private suspend fun deleteAsset(id: Long) {
        try {
            client.delete("https://api.github.com/repos/$repository/releases/assets/$id") {
                githubHeaders()
            }
        } catch (e: ClientRequestException) {
            // 已经不在了也算删掉了
            if (e.response.status != HttpStatusCode.NotFound) throw e
        }
    }

    private fun HttpRequestBuilder.githubHeaders() {
        header("Authorization", "Bearer $token")
        header("Accept", "application/vnd.github+json")
    }

    private fun Exception.isAlreadyExists(): Boolean =
        this is ClientRequestException && response.status == HttpStatusCode.UnprocessableEntity

    /** 超时, 断连和 5xx 可能是暂时的, 值得查一下 GitHub 上的状态再重试. 其他 4xx (如 401, 404) 重试也没用. */
    private fun Exception.isRetryable(): Boolean = this is IOException || this is ServerResponseException

    private companion object {
        const val ASSETS_PER_PAGE = 100
    }
}

private class LocalAssetFile(private val file: File) {
    val size: Long = file.length()

    private val sha256: String by lazy { file.hexDigest("SHA-256") }

    /** GitHub 上的资产与本地文件一致时返回 null, 否则返回不一致之处. 摘要只有 GitHub 给了才比较. */
    fun mismatch(asset: GitHubReleaseAsset): String? {
        if (asset.state != "uploaded") return "state is '${asset.state}', not 'uploaded'"
        if (asset.size != size) return "size is ${asset.size} bytes, the local file has $size bytes"
        val remoteSha256 = asset.sha256() ?: return null
        if (!remoteSha256.equals(sha256, ignoreCase = true)) {
            return "sha256 is $remoteSha256, the local file has $sha256"
        }
        return null
    }

    fun matchDescription(asset: GitHubReleaseAsset): String =
        if (asset.sha256() != null) {
            "the same size ($size bytes) and sha256"
        } else {
            "the same size ($size bytes); GitHub gave no sha256 digest to compare"
        }

    private fun GitHubReleaseAsset.sha256(): String? =
        digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
}

internal fun File.hexDigest(algorithm: String): String {
    val digest = MessageDigest.getInstance(algorithm)
    inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var bytesRead = input.read(buffer)
        while (bytesRead != -1) {
            digest.update(buffer, 0, bytesRead)
            bytesRead = input.read(buffer)
        }
    }
    return digest.digest().joinToString(separator = "") { "%02x".format(it) }
}
