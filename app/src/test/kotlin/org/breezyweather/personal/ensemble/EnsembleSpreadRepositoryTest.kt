package org.breezyweather.personal.ensemble

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.breezyweather.personal.ui.uncertainty.EnsembleLoadState
import org.breezyweather.personal.ui.uncertainty.EnsembleSpreadViewModel
import org.breezyweather.personal.ui.uncertainty.SpreadMetric
import org.breezyweather.sources.personal.openmeteoensemble.json.OpenMeteoEnsembleResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class EnsembleSpreadRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleResponse(): OpenMeteoEnsembleResponse {
        val raw = requireNotNull(
            javaClass.getResourceAsStream("/personal/fixtures/openmeteo_ensemble_ecmwf.json")
        ).bufferedReader().use { it.readText() }
        return json.decodeFromString(OpenMeteoEnsembleResponse.serializer(), raw)
    }

    @Test
    fun `caches overlay ensemble for 30 minutes and refreshes after TTL expires`(@TempDir tempDir: File) =
        runTest(testDispatcher) {
            val cacheStore = EnsembleCacheStore(tempDir)
            var nowMs = 1_797_033_600_000L
            val fetchCount = AtomicInteger(0)

            val repo = EnsembleSpreadRepository(
                cacheStore = cacheStore,
                fetcher = { _, _, _ ->
                    fetchCount.incrementAndGet()
                    sampleResponse()
                },
                nowProvider = { nowMs },
                ioDispatcher = testDispatcher
            )

            val tz = TimeZone.getTimeZone("UTC")

            // First overlay fetch hits network and stores under overlay key
            val first = repo.getOrFetchSpread(14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.PRESSURE)
            fetchCount.get() shouldBe 1
            first.memberCount shouldBe 5
            first.locationKey shouldBe "overlay_ecmwf_ifs025_14.11_121.14"

            // Within 30 minutes: returns cached entry without network call
            nowMs += 15L * 60_000L
            repo.getOrFetchSpread(14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.TEMPERATURE)
            fetchCount.get() shouldBe 1

            // After 30 minutes: refreshes from network
            nowMs += 20L * 60_000L
            repo.getOrFetchSpread(14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.HUMIDITY)
            fetchCount.get() shouldBe 2
        }

    @Test
    fun `falls back to stale cache when network fails after TTL`(@TempDir tempDir: File) =
        runTest(testDispatcher) {
            val cacheStore = EnsembleCacheStore(tempDir)
            var nowMs = 1_797_033_600_000L
            var shouldFail = false

            val repo = EnsembleSpreadRepository(
                cacheStore = cacheStore,
                fetcher = { _, _, _ ->
                    if (shouldFail) throw IOException("Offline")
                    sampleResponse()
                },
                nowProvider = { nowMs },
                ioDispatcher = testDispatcher
            )

            val tz = TimeZone.getTimeZone("UTC")
            val initial = repo.getOrFetchSpread(14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.TEMPERATURE)

            nowMs += 45L * 60_000L
            shouldFail = true

            val fallback = repo.getOrFetchSpread(14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.TEMPERATURE)
            fallback.fetchedAtEpochMs shouldBe initial.fetchedAtEpochMs
        }

    @Test
    fun `EnsembleSpreadViewModel persists toggle preference and skips network while off`(@TempDir tempDir: File) =
        runTest(testDispatcher) {
            val cacheStore = EnsembleCacheStore(tempDir)
            var storedPref = false
            val fetchCount = AtomicInteger(0)

            val repo = EnsembleSpreadRepository(
                cacheStore = cacheStore,
                fetcher = { _, _, _ ->
                    fetchCount.incrementAndGet()
                    sampleResponse()
                },
                nowProvider = { 1_797_033_600_000L },
                prefReader = { storedPref },
                prefWriter = { storedPref = it },
                ioDispatcher = testDispatcher
            )

            val vm = EnsembleSpreadViewModel(repo, testDispatcher, nowProvider = { 1_797_033_600_000L })
            val tz = TimeZone.getTimeZone("UTC")

            // While toggle is OFF, ensureLoaded performs zero network work
            vm.isSpreadEnabled.value shouldBe false
            vm.ensureLoaded("loc_atmo", 14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.TEMPERATURE)
            advanceUntilIdle()
            fetchCount.get() shouldBe 0

            // Turning ON persists pref and loads once across repeated chart metric queries
            vm.toggleSpread()
            storedPref shouldBe true
            vm.isSpreadEnabled.value shouldBe true

            vm.ensureLoaded("loc_atmo", 14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.TEMPERATURE)
            advanceUntilIdle()
            vm.ensureLoaded("loc_atmo", 14.11, 121.14, tz, isNativeEnsemble = false, SpreadMetric.PRESSURE)
            advanceUntilIdle()

            fetchCount.get() shouldBe 1
            val key = vm.stateKey("loc_atmo", isNativeEnsemble = false)
            val latestState = vm.stateFlowFor(key).first { it is EnsembleLoadState.Ready }
            latestState.shouldBeInstanceOf<EnsembleLoadState.Ready>()
        }
}
