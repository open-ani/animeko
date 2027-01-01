/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import groovy.json.JsonOutput
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.gradle.api.GradleException
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.SocketTimeoutException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class GitHubReleaseAssetUploaderTest {
    @TempDir
    lateinit var tempDir: File

    private val assetName = "ani-6.5.1-macos-aarch64.dmg"

    private val localFile: File by lazy {
        tempDir.resolve(assetName).apply { writeBytes(ByteArray(3000) { (it % 251).toByte() }) }
    }

    /** 上传请求的处理方式, 模拟 GitHub 的各种表现. */
    private enum class Upload {
        /** 正常存下, 返回 201. */
        OK,

        /** 完整存下了, 但客户端等响应时超时. */
        STORE_THEN_TIMEOUT,

        /** 只存下一部分 (状态 starter), 然后超时. */
        STARTER_THEN_TIMEOUT,

        /** 什么都没存下就超时. */
        TIMEOUT,

        /** 什么都没存下, 返回 502. */
        BAD_GATEWAY,
    }

    /** 用 MockEngine 模拟的 GitHub release, 只实现上传, 列出资产和删除资产. */
    private class FakeGitHub(
        /** 列表里排在前面的无关资产数, 用来测分页. */
        fillerAssets: Int = 0,
        /** GitHub 是否为资产计算摘要 (2025 年 6 月之前上传的资产没有). */
        private val computeDigest: Boolean = true,
    ) {
        val assets = MutableList(fillerAssets) { i ->
            GitHubReleaseAsset(id = 1L + i, name = "filler-$i.txt", state = "uploaded", size = 1, digest = null)
        }
        val uploadBehaviours = ArrayDeque<Upload>()
        var uploads = 0
        var listRequests = 0
        val deletedIds = mutableListOf<Long>()

        /** 上传时返回 422 但列表里看不到的名字, 模拟 GitHub 列表与上传接口不一致. */
        var hiddenExistingName: String? = null

        private var nextId = 10_000L

        val engine = MockEngine { request ->
            assertEquals("Bearer test-token", request.headers["Authorization"])
            val path = request.url.encodedPath
            when {
                request.method == HttpMethod.Post && request.url.host == "uploads.github.com" &&
                    path == "/repos/open-ani/animeko/releases/42/assets" -> handleUpload(request)

                request.method == HttpMethod.Get && request.url.host == "api.github.com" &&
                    path == "/repos/open-ani/animeko/releases/42/assets" -> handleList(request)

                request.method == HttpMethod.Delete && request.url.host == "api.github.com" &&
                    path.startsWith("/repos/open-ani/animeko/releases/assets/") -> {
                    val id = path.substringAfterLast("/").toLong()
                    deletedIds += id
                    if (assets.removeAll { it.id == id }) {
                        respond("", HttpStatusCode.NoContent)
                    } else {
                        respond("""{"message":"Not Found"}""", HttpStatusCode.NotFound)
                    }
                }

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }

        private suspend fun MockRequestHandleScope.handleUpload(request: HttpRequestData): HttpResponseData {
            uploads++
            val name = request.url.parameters["name"]!!
            val body = request.body.toByteArray()
            assertEquals(request.body.contentLength, body.size.toLong())
            if (assets.any { it.name == name } || name == hiddenExistingName) {
                return respond(
                    """{"message":"Validation Failed","errors":[{"resource":"ReleaseAsset","code":"already_exists","field":"name"}]}""",
                    HttpStatusCode.UnprocessableEntity,
                    jsonHeaders,
                )
            }
            return when (uploadBehaviours.removeFirstOrNull() ?: Upload.OK) {
                Upload.OK -> {
                    store(name, body, "uploaded")
                    respond("{}", HttpStatusCode.Created, jsonHeaders)
                }

                Upload.STORE_THEN_TIMEOUT -> {
                    store(name, body, "uploaded")
                    throw SocketTimeoutException("Socket timeout has expired")
                }

                Upload.STARTER_THEN_TIMEOUT -> {
                    store(name, body.copyOf(body.size / 2), "starter")
                    throw SocketTimeoutException("Socket timeout has expired")
                }

                Upload.TIMEOUT -> throw SocketTimeoutException("Socket timeout has expired")
                Upload.BAD_GATEWAY -> respond("Bad Gateway", HttpStatusCode.BadGateway)
            }
        }

        private fun MockRequestHandleScope.handleList(request: HttpRequestData): HttpResponseData {
            listRequests++
            val perPage = request.url.parameters["per_page"]!!.toInt()
            val page = request.url.parameters["page"]!!.toInt()
            val pageAssets = assets.drop((page - 1) * perPage).take(perPage).map { asset ->
                mapOf(
                    "id" to asset.id,
                    "name" to asset.name,
                    "label" to "",
                    "state" to asset.state,
                    "size" to asset.size,
                    "digest" to asset.digest,
                    "content_type" to "application/octet-stream",
                )
            }
            return respond(JsonOutput.toJson(pageAssets), HttpStatusCode.OK, jsonHeaders)
        }

        fun store(name: String, content: ByteArray, state: String) {
            assets += GitHubReleaseAsset(
                id = nextId++,
                name = name,
                state = state,
                size = content.size.toLong(),
                digest = if (computeDigest) "sha256:" + sha256(content) else null,
            )
        }

        fun asset(name: String): GitHubReleaseAsset? = assets.singleOrNull { it.name == name }

        companion object {
            val jsonHeaders = headersOf("Content-Type", "application/json")
        }
    }

    private val logs = mutableListOf<String>()

    private fun upload(github: FakeGitHub, file: File = localFile) = runBlocking {
        HttpClient(github.engine) { configureReleaseUploadClient() }.use { client ->
            GitHubReleaseAssetUploader(
                client = client,
                repository = "open-ani/animeko",
                releaseId = "42",
                token = "test-token",
                log = { logs += it },
                retryDelay = { Duration.ZERO },
            ).upload(file, assetName, ContentType.Application.OctetStream)
        }
    }

    private fun assertStoredCompletely(github: FakeGitHub) {
        val asset = github.asset(assetName)!!
        assertEquals("uploaded", asset.state)
        assertEquals(localFile.length(), asset.size)
        assertEquals("sha256:" + sha256(localFile.readBytes()), asset.digest)
    }

    @Test
    fun `uploads a new asset`() {
        val github = FakeGitHub()
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(0, github.listRequests)
        assertStoredCompletely(github)
    }

    @Test
    fun `timeout after GitHub stored the whole asset counts as success`() {
        val github = FakeGitHub()
        github.uploadBehaviours += Upload.STORE_THEN_TIMEOUT
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(1, github.listRequests)
        assertEquals(emptyList(), github.deletedIds)
        assertStoredCompletely(github)
        assertTrue(logs.any { "Treating the upload as successful" in it }, logs.joinToString("\n"))
    }

    @Test
    fun `timeout after GitHub stored the whole asset counts as success without a digest`() {
        val github = FakeGitHub(computeDigest = false)
        github.uploadBehaviours += Upload.STORE_THEN_TIMEOUT
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(emptyList(), github.deletedIds)
    }

    @Test
    fun `timeout leaving an incomplete asset deletes it and uploads again`() {
        val github = FakeGitHub()
        github.uploadBehaviours += Upload.STARTER_THEN_TIMEOUT
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(1, github.deletedIds.size)
        assertStoredCompletely(github)
    }

    @Test
    fun `timeout without a stored asset uploads again`() {
        val github = FakeGitHub()
        github.uploadBehaviours += Upload.TIMEOUT
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(emptyList(), github.deletedIds)
        assertStoredCompletely(github)
    }

    @Test
    fun `server error is retried`() {
        val github = FakeGitHub()
        github.uploadBehaviours += Upload.BAD_GATEWAY
        upload(github)
        assertEquals(2, github.uploads)
        assertStoredCompletely(github)
    }

    @Test
    fun `finds the asset on a later page`() {
        val github = FakeGitHub(fillerAssets = 150)
        github.uploadBehaviours += Upload.STORE_THEN_TIMEOUT
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(2, github.listRequests)
        assertEquals(emptyList(), github.deletedIds)
    }

    @Test
    fun `incomplete asset on a later page is deleted`() {
        val github = FakeGitHub(fillerAssets = 100)
        github.uploadBehaviours += Upload.STARTER_THEN_TIMEOUT
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(1, github.deletedIds.size)
        assertStoredCompletely(github)
    }

    @Test
    fun `gives up after three failed uploads`() {
        val github = FakeGitHub()
        repeat(3) { github.uploadBehaviours += Upload.STARTER_THEN_TIMEOUT }
        val e = assertFailsWith<GradleException> { upload(github) }
        assertIs<SocketTimeoutException>(e.cause)
        assertEquals(3, github.uploads)
        assertEquals(3, github.deletedIds.size)
        // 不留下不完整的资产, 下次重跑能直接上传
        assertNull(github.asset(assetName))
    }

    @Test
    fun `existing asset with the same size is skipped on 422`() {
        val github = FakeGitHub(computeDigest = false)
        github.store(assetName, localFile.readBytes(), "uploaded")
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(emptyList(), github.deletedIds)
        assertTrue(logs.any { "Skipping the upload" in it }, logs.joinToString("\n"))
    }

    @Test
    fun `existing asset with the same sha256 is skipped on 422`() {
        val github = FakeGitHub()
        github.store(assetName, localFile.readBytes(), "uploaded")
        upload(github)
        assertEquals(1, github.uploads)
        assertEquals(emptyList(), github.deletedIds)
    }

    @Test
    fun `existing truncated asset is replaced on 422`() {
        val github = FakeGitHub(computeDigest = false)
        github.store(assetName, localFile.readBytes().copyOf(1000), "uploaded")
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(1, github.deletedIds.size)
        assertEquals(localFile.length(), github.asset(assetName)!!.size)
    }

    @Test
    fun `existing asset in starter state is replaced on 422`() {
        val github = FakeGitHub()
        github.store(assetName, localFile.readBytes(), "starter")
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(1, github.deletedIds.size)
        assertStoredCompletely(github)
    }

    @Test
    fun `existing asset with the same size but another sha256 is replaced on 422`() {
        val github = FakeGitHub()
        github.store(assetName, ByteArray(localFile.length().toInt()), "uploaded")
        upload(github)
        assertEquals(2, github.uploads)
        assertEquals(1, github.deletedIds.size)
        assertStoredCompletely(github)
    }

    @Test
    fun `422 without a listed asset fails after three attempts`() {
        val github = FakeGitHub()
        github.hiddenExistingName = assetName
        val e = assertFailsWith<GradleException> { upload(github) }
        val cause = assertIs<ClientRequestException>(e.cause)
        assertEquals(HttpStatusCode.UnprocessableEntity, cause.response.status)
        assertEquals(3, github.uploads)
        assertEquals(emptyList(), github.deletedIds)
    }

    @Test
    fun `other client errors are not retried`() {
        val engine = MockEngine { respond("""{"message":"Bad credentials"}""", HttpStatusCode.Unauthorized) }
        val e = assertFailsWith<ClientRequestException> {
            runBlocking {
                HttpClient(engine) { configureReleaseUploadClient() }.use { client ->
                    GitHubReleaseAssetUploader(
                        client = client,
                        repository = "open-ani/animeko",
                        releaseId = "42",
                        token = "test-token",
                        log = { logs += it },
                        retryDelay = { Duration.ZERO },
                    ).upload(localFile, assetName, ContentType.Application.OctetStream)
                }
            }
        }
        assertEquals(HttpStatusCode.Unauthorized, e.response.status)
        assertEquals(1, engine.requestHistory.size)
    }

    @Test
    fun `parses GitHub's asset list`() {
        val json = """
            [
              {
                "url": "https://api.github.com/repos/open-ani/animeko/releases/assets/312345678",
                "id": 312345678,
                "node_id": "RA_kwDOKX",
                "name": "ani-6.5.1-macos-aarch64.dmg",
                "label": "",
                "uploader": {"login": "github-actions[bot]", "id": 41898282, "type": "Bot", "site_admin": false},
                "content_type": "application/octet-stream",
                "state": "uploaded",
                "size": 471859200,
                "digest": "sha256:9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
                "download_count": 0,
                "created_at": "2026-12-20T10:00:00Z",
                "updated_at": "2026-12-20T10:05:00Z",
                "browser_download_url": "https://github.com/open-ani/animeko/releases/download/v6.5.1/ani-6.5.1-macos-aarch64.dmg"
              },
              {
                "id": 7,
                "name": "ani-6.5.1-macos-aarch64.dmg.sha1",
                "state": "starter",
                "size": 0,
                "digest": null
              }
            ]
        """.trimIndent()
        assertEquals(
            listOf(
                GitHubReleaseAsset(
                    id = 312345678,
                    name = "ani-6.5.1-macos-aarch64.dmg",
                    state = "uploaded",
                    size = 471859200,
                    digest = "sha256:9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
                ),
                GitHubReleaseAsset(id = 7, name = "ani-6.5.1-macos-aarch64.dmg.sha1", state = "starter", size = 0, digest = null),
            ),
            parseGitHubReleaseAssets(json),
        )
    }

    private companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
