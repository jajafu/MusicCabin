package com.metrolist.music.utils

import com.metrolist.music.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class UpdaterBrandingTest {
    @Test
    fun `branded and historical release assets remain recognized`() {
        val names = listOf(
            "MusicCabin-v13.6.75-car.apk",
            "MusicCabin-v13.8.33-car-gms.apk",
            "Metrolist-AndroidCar-v13.6.73-car.apk",
            "Metrolist.apk",
            "Metrolist-with-Google-Cast.apk",
            "app-arm64-v8a-release.apk",
            "MusicCabin-v13.6.75-car.apk.sha256",
            "unrelated.apk",
        )
        val assets = Updater.parseAssets(JSONArray().apply {
            names.forEach { name ->
                put(JSONObject().apply {
                    put("name", name)
                    put("browser_download_url", "https://github.com/jajafu/MusicCabin/releases/download/v13.6.75-car/$name")
                    put("size", 123L)
                })
            }
        }, useAuthenticatedApiUrl = false)

        assertEquals(names.take(6), assets.map { it.name })
        assertEquals(listOf("foss", "gms", "foss", "foss", "gms", "foss"), assets.map { it.variant })
        assertEquals(listOf("universal", "universal", "universal", "universal", "universal", "arm64-v8a"), assets.map { it.architecture })
    }

    @Test
    fun `private release parsing uses GitHub API asset url and strips auth on redirect hosts`() {
        val apiBase = "https://api.github.com/repos/example-owner/example-private-releases"
        val assetApiUrl = "$apiBase/releases/assets/42"
        val assets = Updater.parseAssets(JSONArray().put(JSONObject().apply {
            put("name", "MusicCabin-v13.8.33-car-gms.apk")
            put("url", assetApiUrl)
            put("browser_download_url", "https://github.com/example-owner/example-private-releases/releases/download/v13.8.33-car-gms/MusicCabin-v13.8.33-car-gms.apk")
            put("size", 456L)
        }), useAuthenticatedApiUrl = true)

        assertEquals(1, assets.size)
        assertEquals("gms", assets.single().variant)
        assertEquals(assetApiUrl, assets.single().downloadUrl)
        assertEquals(
            "https://github.com/example-owner/example-private-releases/releases",
            Updater.deriveReleasesWebUrl(apiBase),
        )
        assertTrue(Updater.shouldAttachAuthHeader(assetApiUrl, apiBase, "github_pat_example"))
        assertFalse(
            Updater.shouldAttachAuthHeader(
                "https://objects.githubusercontent.com/github-production-release-asset/12345",
                apiBase,
                "github_pat_example",
            ),
        )
        assertFalse(Updater.shouldAttachAuthHeader(assetApiUrl, apiBase, ""))
    }

    @Test
    fun `current MusicCabin release matches current variant asset`() {
        val fossAssetName = "MusicCabin-v13.6.75-car.apk"
        val gmsAssetName = "MusicCabin-v13.6.75-car-gms.apk"
        val assets = Updater.parseAssets(JSONArray().apply {
            put(JSONObject().apply {
                put("name", fossAssetName)
                put("browser_download_url", "https://github.com/jajafu/MusicCabin/releases/download/v13.6.75-car/$fossAssetName")
                put("size", 123L)
            })
            put(JSONObject().apply {
                put("name", gmsAssetName)
                put("browser_download_url", "https://github.com/example-owner/example-private-releases/releases/download/v13.6.75-car-gms/$gmsAssetName")
                put("size", 456L)
            })
        }, useAuthenticatedApiUrl = false)
        val release = ReleaseInfo("v13.6.75-car", "MusicCabin v13.6.75-car", "", "", assets)
        val expectedUrl = if (BuildConfig.CAST_AVAILABLE) assets[1].downloadUrl else assets[0].downloadUrl
        assertEquals(expectedUrl, Updater.getDownloadUrlForCurrentVariant(release))
    }

    @Test
    fun `branded release titles compare correctly with installed and historical versions`() {
        assertTrue(Updater.isUpdateAvailable("13.6.74", "MusicCabin v13.6.75-car"))
        assertFalse(Updater.isUpdateAvailable("13.6.75", "MusicCabin v13.6.75-car"))
        assertFalse(Updater.isUpdateAvailable("13.6.75", "MusicCabin v13.6.73-car"))
        assertEquals(0, Updater.compareVersions("v13.6.73-car", "MusicCabin v13.6.73-car"))
    }
}
