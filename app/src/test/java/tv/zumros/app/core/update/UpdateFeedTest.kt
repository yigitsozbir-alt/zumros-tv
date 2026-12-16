package tv.zumros.app.core.update

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateFeedTest {

    private val feed = UpdateFeed("example-owner/example-app")
    private val base = "https://github.com/example-owner/example-app/releases/download"
    private val hash = "ab".repeat(32)
    private val certificate = "cd".repeat(32)
    private val otherCertificate = "ef".repeat(32)

    private fun asset(name: String, url: String) = """{"name": "$name", "browser_download_url": "$url"}"""

    private fun release(
        tag: String = "v0.2.0",
        manifest: String? = "$base/$tag/update.json",
        apk: String? = "$base/$tag/app-release.apk",
    ): String {
        val assets = listOfNotNull(
            asset("notes.txt", "$base/$tag/notes.txt"),
            manifest?.let { asset("update.json", it) },
            apk?.let { asset("app-release.apk", it) },
        )
        return """{"tag_name": "$tag", "body": "notes", "assets": [${assets.joinToString()}]}"""
    }

    private fun manifest(
        tag: String = "v0.2.0",
        versionCode: String = "2",
        versionName: String = "0.2.0",
        sha256: String = hash,
        certificateSha256: String = certificate,
        apk: String = "app-release.apk",
    ) = """{"tag": "$tag", "versionCode": $versionCode, "versionName": "$versionName",
        | "sha256": "$sha256", "certificateSha256": "$certificateSha256", "apk": "$apk"}""".trimMargin()

    private fun assets(json: String = release()): ReleaseAssets = (feed.assets(json) as ReleaseRead.Found).assets

    private fun refusedRelease(json: String): UpdateRefusal = (feed.assets(json) as ReleaseRead.Refused).reason

    private fun check(
        manifest: String = manifest(),
        installed: Long = 1,
        assets: ReleaseAssets = assets(),
        signers: Set<String> = setOf(certificate),
    ): UpdateCheck = feed.check(assets, manifest, installed, signers)

    private fun refused(manifest: String, assets: ReleaseAssets = assets()): UpdateRefusal =
        (check(manifest, assets = assets) as UpdateCheck.Refused).reason

    private val latest = "https://api.github.com/repos/example-owner/example-app/releases/latest"
    private val manifestUrl = "$base/v0.2.0/update.json"
    private val asked = mutableListOf<String>()

    /** The lookup, with [answers] given for each address it asks; any other address is not there. */
    private suspend fun lookup(
        installed: Long = 1,
        signers: Set<String> = setOf(certificate),
        answers: Map<String, FetchedText>,
    ): UpdateLookup =
        feed.lookup(installed, signers) { url ->
            asked += url
            answers[url] ?: FetchedText.Absent
        }

    @Test
    fun `the latest release is asked of the repository it was built for`() {
        assertEquals("https://api.github.com/repos/example-owner/example-app/releases/latest", feed.latestReleaseUrl)
    }

    @Test
    fun `a release with a manifest and a package gives both addresses`() {
        assertEquals(
            ReleaseAssets("v0.2.0", "$base/v0.2.0/update.json", "$base/v0.2.0/app-release.apk"),
            assets(),
        )
    }

    @Test
    fun `a newer version is offered with everything the manifest states`() {
        assertEquals(
            UpdateCheck.Available(
                UpdateOffer("v0.2.0", 2, "0.2.0", hash, certificate, "$base/v0.2.0/app-release.apk"),
            ),
            check(),
        )
    }

    @Test
    fun `a pre-release style version name is offered under its own tag`() {
        val tag = "v0.2.0-m2"
        val offer = check(manifest(tag = tag, versionName = "0.2.0-m2"), assets = assets(release(tag = tag)))
        assertEquals("v0.2.0-m2", (offer as UpdateCheck.Available).offer.tag)
    }

    @Test
    fun `the installed version is not offered again`() {
        assertEquals(UpdateCheck.UpToDate, check(installed = 2))
    }

    @Test
    fun `an older version is not offered`() {
        assertEquals(UpdateCheck.UpToDate, check(installed = 3))
    }

    @Test
    fun `hashes written in capitals are read as the same hashes`() {
        val offer = (check(manifest(sha256 = hash.uppercase(), certificateSha256 = certificate.uppercase())) as UpdateCheck.Available).offer
        assertEquals(hash, offer.sha256)
        assertEquals(certificate, offer.certificateSha256)
    }

    @Test
    fun `a release without a manifest is refused`() {
        assertEquals(UpdateRefusal.MANIFEST_MISSING, refusedRelease(release(manifest = null)))
    }

    @Test
    fun `a release without a package is refused`() {
        assertEquals(UpdateRefusal.PACKAGE_MISSING, refusedRelease(release(apk = null)))
    }

    @Test
    fun `a release without assets is refused`() {
        assertEquals(UpdateRefusal.MANIFEST_MISSING, refusedRelease("""{"tag_name": "v0.2.0", "assets": []}"""))
        assertEquals(UpdateRefusal.UNREADABLE, refusedRelease("""{"tag_name": "v0.2.0"}"""))
    }

    @Test
    fun `an answer that is not a release is refused`() {
        for (text in listOf("", "not json", "[]", "\"text\"", """{"assets": []}""", """{"tag_name": 7, "assets": []}""", """{"tag_name": "v0.2.0", "assets": [}""")) {
            assertEquals(text, UpdateRefusal.UNREADABLE, refusedRelease(text))
        }
    }

    @Test
    fun `a tag that is not a version is refused`() {
        for (tag in listOf("latest", "0.2.0", "v2", "v0.2", "v0.2.0/../v0.1.0", "v0.2.0 ", "V0.2.0")) {
            assertEquals(tag, UpdateRefusal.UNREADABLE, refusedRelease(release(tag = tag)))
        }
    }

    @Test
    fun `a manifest kept anywhere but in its own release is refused`() {
        val elsewhere = listOf(
            "http://github.com/example-owner/example-app/releases/download/v0.2.0/update.json",
            "https://github.com.example.com/example-owner/example-app/releases/download/v0.2.0/update.json",
            "https://example.com/example-owner/example-app/releases/download/v0.2.0/update.json",
            "https://github.com/other-owner/example-app/releases/download/v0.2.0/update.json",
            "https://github.com/example-owner/example-app/releases/download/v0.1.0/update.json",
            "https://github.com/example-owner/example-app/releases/download/v0.2.0/extra/update.json",
            "https://github.com/example-owner/example-app/releases/download/v0.2.0/update.json/more",
            "https://user@github.com/example-owner/example-app/releases/download/v0.2.0/update.json",
            "https://github.com:8443/example-owner/example-app/releases/download/v0.2.0/update.json",
            "https://github.com/example-owner/example-app/releases/download/v0.2.0/update.json?x=1",
            "not an address",
            "",
        )
        for (url in elsewhere) {
            assertEquals(url, UpdateRefusal.FOREIGN_ADDRESS, refusedRelease(release(manifest = url)))
        }
    }

    @Test
    fun `a package kept anywhere but in its own release is refused`() {
        val elsewhere = listOf(
            "https://example.com/app-release.apk",
            "https://github.com/example-owner/example-app/releases/download/v0.1.0/app-release.apk",
            "https://github.com/other-owner/other-app/releases/download/v0.2.0/app-release.apk",
            "http://github.com/example-owner/example-app/releases/download/v0.2.0/app-release.apk",
        )
        for (url in elsewhere) {
            assertEquals(url, UpdateRefusal.FOREIGN_ADDRESS, refusedRelease(release(apk = url)))
        }
    }

    @Test
    fun `a manifest written for another release is refused`() {
        assertEquals(UpdateRefusal.TAG_MISMATCH, refused(manifest(tag = "v0.3.0", versionName = "0.3.0")))
    }

    @Test
    fun `a manifest whose version name is not its tag is refused`() {
        assertEquals(UpdateRefusal.INVALID_MANIFEST, refused(manifest(versionName = "0.2.1")))
        assertEquals(UpdateRefusal.INVALID_MANIFEST, refused(manifest(versionName = "")))
    }

    @Test
    fun `a manifest without a usable version code is refused`() {
        for (code in listOf("0", "-1", "\"two\"", "1.5", "null")) {
            assertEquals(code, UpdateRefusal.INVALID_MANIFEST, refused(manifest(versionCode = code)))
        }
    }

    @Test
    fun `a manifest without a whole package hash is refused`() {
        for (value in listOf("", "ab", hash.dropLast(1), hash + "ab", "zz".repeat(32))) {
            assertEquals(value, UpdateRefusal.INVALID_MANIFEST, refused(manifest(sha256 = value)))
        }
    }

    @Test
    fun `a manifest without a whole certificate fingerprint is refused`() {
        for (value in listOf("", certificate.dropLast(2), "61:cd".repeat(16), "zz".repeat(32))) {
            assertEquals(value, UpdateRefusal.INVALID_MANIFEST, refused(manifest(certificateSha256 = value)))
        }
    }

    @Test
    fun `a manifest that names another file is refused`() {
        assertEquals(UpdateRefusal.INVALID_MANIFEST, refused(manifest(apk = "other.apk")))
    }

    @Test
    fun `a manifest that leaves a field out is refused`() {
        val whole = mapOf(
            "tag" to "\"v0.2.0\"", "versionCode" to "2", "versionName" to "\"0.2.0\"",
            "sha256" to "\"$hash\"", "certificateSha256" to "\"$certificate\"", "apk" to "\"app-release.apk\"",
        )
        for (left in whole.keys) {
            val text = whole.filterKeys { it != left }.entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\": ${it.value}" }
            val expected = if (left == "tag") UpdateRefusal.TAG_MISMATCH else UpdateRefusal.INVALID_MANIFEST
            assertEquals(left, expected, refused(text))
        }
    }

    @Test
    fun `a manifest that is not a manifest is refused`() {
        for (text in listOf("", "not json", "[]", "{", "null")) {
            assertEquals(text, UpdateRefusal.INVALID_MANIFEST, refused(text))
        }
    }

    @Test
    fun `an invalid manifest is refused even when its version is not newer`() {
        assertEquals(
            UpdateCheck.Refused(UpdateRefusal.INVALID_MANIFEST),
            check(manifest(sha256 = "ab"), installed = 9),
        )
    }

    /** The installed app can only take an update signed with its own key: anything else is not offered at all. */
    @Test
    fun `a release signed with another key than the installed app is not offered`() {
        assertEquals(
            UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH),
            check(manifest(certificateSha256 = otherCertificate)),
        )
    }

    @Test
    fun `a release signed with another key is refused even when it is not newer`() {
        assertEquals(
            UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH),
            check(manifest(certificateSha256 = otherCertificate), installed = 9),
        )
    }

    @Test
    fun `an installed app signed by more than the release's key is not offered the release`() {
        assertEquals(
            UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH),
            check(signers = setOf(certificate, otherCertificate)),
        )
        assertEquals(UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH), check(signers = emptySet()))
    }

    /** The fixture is what `tools/release/update-manifest.sh` prints; its own test compares the two. */
    @Test
    fun `the manifest the release workflow writes is read as it stands`() {
        val text = checkNotNull(javaClass.getResourceAsStream("/update/update.json")) { "fixture missing" }
            .bufferedReader().use { it.readText() }
        val zumros = UpdateFeed("yigitsozbir-alt/zumros-tv")
        val download = "https://github.com/yigitsozbir-alt/zumros-tv/releases/download/v0.2.0"
        val assets = ReleaseAssets("v0.2.0", "$download/update.json", "$download/app-release.apk")
        assertEquals(
            UpdateCheck.Available(
                UpdateOffer(
                    tag = "v0.2.0",
                    versionCode = 2,
                    versionName = "0.2.0",
                    sha256 = "2b7febd814cf3b00629632f9097215b1697b71ce0e5fc0bf7a62dd0dbf16131b",
                    certificateSha256 = "fedcba9876543210".repeat(4),
                    apkUrl = "$download/app-release.apk",
                ),
            ),
            zumros.check(assets, text, installedVersionCode = 1, installedSigners = setOf("fedcba9876543210".repeat(4))),
        )
    }

    // --- The lookup, from the release to the offer ---

    @Test
    fun `the lookup reads the latest release, then its manifest, and offers the newer version`() = runTest {
        val found = lookup(answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Body(manifest())))
        assertEquals(
            UpdateLookup.Available(UpdateOffer("v0.2.0", 2, "0.2.0", hash, certificate, "$base/v0.2.0/app-release.apk")),
            found,
        )
        assertEquals(listOf(latest, manifestUrl), asked)
    }

    /** Deleting the release is how the owner withdraws an update: the next check lifts the block. */
    @Test
    fun `no release at all offers nothing`() = runTest {
        assertEquals(UpdateLookup.UpToDate, lookup(answers = mapOf(latest to FetchedText.Absent)))
        assertEquals(listOf(latest), asked)
    }

    @Test
    fun `a release that could not be fetched is told apart from no release`() = runTest {
        assertEquals(UpdateLookup.Unreachable, lookup(answers = mapOf(latest to FetchedText.Failed)))
        assertEquals(listOf(latest), asked)
    }

    @Test
    fun `a release that fails its checks offers nothing`() = runTest {
        assertEquals(UpdateLookup.UpToDate, lookup(answers = mapOf(latest to FetchedText.Body("not a release"))))
        assertEquals(UpdateLookup.UpToDate, lookup(answers = mapOf(latest to FetchedText.Body(release(manifest = null)))))
        assertEquals(listOf(latest, latest), asked)
    }

    @Test
    fun `a manifest that is not there offers nothing`() = runTest {
        assertEquals(
            UpdateLookup.UpToDate,
            lookup(answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Absent)),
        )
    }

    @Test
    fun `a manifest that could not be fetched is told apart from one that is not there`() = runTest {
        assertEquals(
            UpdateLookup.Unreachable,
            lookup(answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Failed)),
        )
    }

    @Test
    fun `a manifest that fails its checks offers nothing`() = runTest {
        assertEquals(
            UpdateLookup.UpToDate,
            lookup(answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Body(manifest(sha256 = "ab")))),
        )
    }

    @Test
    fun `the lookup offers nothing signed with another key than the installed app`() = runTest {
        val answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Body(manifest()))
        assertEquals(UpdateLookup.UpToDate, lookup(signers = setOf(otherCertificate), answers = answers))
    }

    @Test
    fun `the lookup does not offer the installed version or an older one`() = runTest {
        val answers = mapOf(latest to FetchedText.Body(release()), manifestUrl to FetchedText.Body(manifest()))
        assertEquals(UpdateLookup.UpToDate, lookup(installed = 2, answers = answers))
        assertEquals(UpdateLookup.UpToDate, lookup(installed = 3, answers = answers))
    }
}
