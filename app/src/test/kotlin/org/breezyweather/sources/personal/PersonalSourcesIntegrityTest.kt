package org.breezyweather.sources.personal

import android.content.Context
import android.content.SharedPreferences
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldNotBeZero
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkClass
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import okhttp3.OkHttpClient
import org.breezyweather.BreezyWeather
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.Source
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.personal.aqi.LiveAqiConfigSource
import org.breezyweather.personal.ensemble.EnsembleCacheStore
import org.breezyweather.personal.fallback.PersonalFallbackConfigSource
import org.breezyweather.personal.fallback.WeatherFallbackStore
import org.breezyweather.personal.settings.PersonalActionPreference
import org.breezyweather.personal.settings.PersonalSwitchPreference
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.personal.aqi.FmiSilamGlobalAqiService
import org.breezyweather.sources.personal.aqi.NasaGeosCfAqiService
import org.breezyweather.sources.personal.ecmwfaifs.EcmwfAifsService
import org.breezyweather.sources.personal.googleweather.GoogleMetNetService
import org.breezyweather.sources.personal.googleweather.GoogleWeatherNextService
import org.breezyweather.sources.personal.googleweather.GoogleWeatherSharedConfig
import org.breezyweather.sources.personal.openmeteoensemble.OpenMeteoEnsembleService
import org.breezyweather.sources.personal.panahon.PanahonAtmoService
import org.breezyweather.ui.settings.preference.PreferenceToken
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import java.util.Locale

class PersonalSourcesIntegrityTest {

    private lateinit var context: Context
    private lateinit var prefsBackingStores: MutableMap<String, MutableMap<String, String?>>

    @BeforeEach
    fun setUp() {
        resetSettingsManagerSingleton()
        prefsBackingStores = mutableMapOf()
        context = mockk(relaxed = true) {
            every { packageName } returns "io.solace.weather.debug"
            every { getString(any()) } answers { "str_${firstArg<Int>()}" }
            every { getSharedPreferences(any(), any()) } answers {
                val storeName = firstArg<String>()
                val map = prefsBackingStores.getOrPut(storeName) { mutableMapOf() }
                createMockSharedPreferences(map)
            }
        }
        val appInstance = mockk<BreezyWeather>(relaxed = true) {
            every { debugMode } returns false
        }
        mockkObject(BreezyWeather.Companion)
        every { BreezyWeather.instance } returns appInstance
        mockkStatic("org.breezyweather.common.extensions.LanguageExtensionsKt")
        every { context.currentLocale } returns Locale.US
    }

    @AfterEach
    fun tearDown() {
        resetSettingsManagerSingleton()
        unmockkAll()
    }

    @Test
    fun `SourceManager has unique IDs and non-zero unique LazyColumn preference keys for all personal sources`() {
        val personalBundle = createPersonalSources(context)
        val sourceManager = createSourceManager(context, personalBundle)

        val allWeatherSources = sourceManager.getWeatherSources()
        val allFeatureSources = sourceManager.getFeatureSources()
        val allConfigurableSources = sourceManager.getConfigurableSources()

        // Verify global uniqueness across SourceManager collections
        allWeatherSources.map { it.id }.distinct() shouldHaveSize allWeatherSources.size
        allFeatureSources.map { it.id }.distinct() shouldHaveSize allFeatureSources.size
        allConfigurableSources.map { it.id }.distinct() shouldHaveSize allConfigurableSources.size

        // Verify all 7 personal sources have unique IDs and non-blank names
        val personalIds = personalBundle.allSources.map { it.id }
        personalIds.distinct() shouldHaveSize personalBundle.allSources.size
        personalBundle.allSources.forEach { source ->
            source.id.isNotBlank() shouldBe true
            source.name.isNotBlank() shouldBe true
        }

        // Verify every personal ConfigurableSource has valid non-zero resources & unique LazyColumn keys
        val personalConfigurable = personalBundle.allSources.filterIsInstance<ConfigurableSource>()
        personalConfigurable.shouldContainExactlyInAnyOrder(
            personalBundle.googleWeatherNext,
            personalBundle.googleMetNet,
            personalBundle.panahonAtmo,
            personalBundle.openMeteoEnsemble,
            personalBundle.liveAqiConfig,
            personalBundle.fallbackConfig
        )

        val lazyColumnKeys = mutableListOf<String>()
        personalConfigurable.forEach { source ->
            val prefs = source.getPreferences(context)
            prefs.shouldNotBeEmpty()
            prefs.forEach { pref ->
                when (pref) {
                    is EditTextPreference -> {
                        pref.titleId.shouldNotBeZero()
                        lazyColumnKeys += PreferenceToken.EditTextPreference(pref.titleId).preferenceKey
                    }

                    is ListPreference -> {
                        pref.titleId.shouldNotBeZero()
                        pref.valueArrayId.shouldNotBeZero()
                        pref.nameArrayId.shouldNotBeZero()
                        pref.selectedKey.isNotBlank() shouldBe true
                        lazyColumnKeys += PreferenceToken.ListPreference(pref.titleId).preferenceKey
                    }

                    is PersonalSwitchPreference -> {
                        pref.titleId.shouldNotBeZero()
                        pref.summaryOnId.shouldNotBeZero()
                        pref.summaryOffId.shouldNotBeZero()
                        lazyColumnKeys += PreferenceToken.SwitchPreference(pref.titleId).preferenceKey
                    }

                    is PersonalActionPreference -> {
                        pref.titleId.shouldNotBeZero()
                        lazyColumnKeys += PreferenceToken.ClickablePreference(pref.titleId).preferenceKey
                    }
                }
            }
        }

        // Explicitly guards against GoogleWeatherNextService & GoogleMetNetService sharing the same titleId
        lazyColumnKeys.distinct() shouldHaveSize lazyColumnKeys.size
    }

    @Test
    fun `legacy google_weather_personal ID migrates safely in SourceManager and SettingsManager`() {
        val personalBundle = createPersonalSources(context)
        val sourceManager = createSourceManager(context, personalBundle)

        GoogleWeatherSharedConfig.migrateLegacySourceId("google_weather_personal") shouldBe
            GoogleWeatherNextService.SOURCE_ID
        GoogleWeatherSharedConfig.migrateLegacySourceId("openmeteo") shouldBe "openmeteo"

        sourceManager.getSource("google_weather_personal")
            .shouldBeInstanceOf<GoogleWeatherNextService>()
            .id shouldBe GoogleWeatherNextService.SOURCE_ID
        sourceManager.getFeatureSource("google_weather_personal")
            .shouldBeInstanceOf<GoogleWeatherNextService>()
            .id shouldBe GoogleWeatherNextService.SOURCE_ID
        sourceManager.getWeatherSource("google_weather_personal")
            .shouldBeInstanceOf<GoogleWeatherNextService>()
            .id shouldBe GoogleWeatherNextService.SOURCE_ID

        // Simulate a stale saved default_weather_source preference from before the WeatherNext/MetNet split
        val defaultStore = prefsBackingStores.getOrPut("${context.packageName}_preferences") { mutableMapOf() }
        defaultStore["default_weather_source"] = "google_weather_personal"
        SettingsManager.getInstance(context).defaultForecastSource shouldBe GoogleWeatherNextService.SOURCE_ID
    }

    @Test
    fun `invalid persisted ListPreference values in personal sources fall back to valid defaults`() {
        prefsBackingStores["source_google_weather_personal_preferences"] = mutableMapOf(
            "ai_fallback_mode" to "corrupted_value"
        )
        prefsBackingStores["source_panahon_atmo_preferences"] = mutableMapOf(
            "model" to "removed_model"
        )
        prefsBackingStores["source_openmeteo_ensemble_personal_preferences"] = mutableMapOf(
            "model" to "unknown_ensemble",
            "headline_stat" to "p999"
        )
        prefsBackingStores["source_live_aqi_personal_config_preferences"] = mutableMapOf(
            "search_radius_km" to "999"
        )

        val bundle = createPersonalSources(context)

        val googleNextListPref = bundle.googleWeatherNext.getPreferences(context)
            .filterIsInstance<ListPreference>().single()
        googleNextListPref.selectedKey shouldBe "ecmwf_aifs"

        val panahonListPref = bundle.panahonAtmo.getPreferences(context)
            .filterIsInstance<ListPreference>().single()
        panahonListPref.selectedKey shouldBe "atmo"

        val ensembleListPrefs = bundle.openMeteoEnsemble.getPreferences(context)
            .filterIsInstance<ListPreference>()
        ensembleListPrefs[0].selectedKey shouldBe "ecmwf_ifs025"
        ensembleListPrefs[1].selectedKey shouldBe "mean"

        val liveAqiListPref = bundle.liveAqiConfig.getPreferences(context)
            .filterIsInstance<ListPreference>().single()
        liveAqiListPref.selectedKey shouldBe "50"
    }

    @Test
    fun `Compare Models exposes FMI SILAM Global v6_1 and honest keyless fallback labels`() {
        val personalBundle = createPersonalSources(context)
        val sourceManager = createSourceManager(context, personalBundle)
        val repo = org.breezyweather.personal.ui.compare.ModelCompareRepository(context, sourceManager) { 0L }

        val loc = breezyweather.domain.location.model.Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = java.util.TimeZone.getTimeZone("Asia/Manila"),
            countryCode = "PH",
            forecastSource = "panahon_atmo"
        )
        val models = repo.getAvailableModels(loc)
        val byId = models.associateBy { it.compareId }

        val silam = byId[FmiSilamGlobalAqiService.SOURCE_ID]
        silam?.displayName shouldBe "FMI SILAM Global v6.1"
        silam?.supportsAirQuality shouldBe true
        silam?.isConfigured shouldBe true

        byId[GoogleWeatherNextService.SOURCE_ID]?.displayName shouldBe "Google WeatherNext (AIFS fallback)"
        byId[GoogleMetNetService.SOURCE_ID]?.displayName shouldBe "MetNet (Open-Meteo 15m)"
    }

    private data class PersonalSourcesBundle(
        val ecmwfAifs: EcmwfAifsService,
        val fmiSilamGlobal: FmiSilamGlobalAqiService,
        val googleWeatherNext: GoogleWeatherNextService,
        val googleMetNet: GoogleMetNetService,
        val liveAqiConfig: LiveAqiConfigSource,
        val nasaGeosCf: NasaGeosCfAqiService,
        val openMeteoEnsemble: OpenMeteoEnsembleService,
        val panahonAtmo: PanahonAtmoService,
        val fallbackConfig: PersonalFallbackConfigSource,
    ) {
        val allSources: List<Source> = listOf(
            ecmwfAifs,
            fmiSilamGlobal,
            googleWeatherNext,
            googleMetNet,
            liveAqiConfig,
            nasaGeosCf,
            openMeteoEnsemble,
            panahonAtmo,
            fallbackConfig
        )
    }

    private fun createPersonalSources(ctx: Context): PersonalSourcesBundle {
        val retrofitBuilder = mockk<Retrofit.Builder>(relaxed = true)
        val okHttpClient = OkHttpClient()
        val converterFactory = mockk<Converter.Factory>(relaxed = true)
        val callAdapterFactory = RxJava3CallAdapterFactory.create()
        val ensembleCacheStore = mockk<EnsembleCacheStore>(relaxed = true)

        val sharedConfig = GoogleWeatherSharedConfig(ctx)
        val ecmwfAifs = EcmwfAifsService(okHttpClient, retrofitBuilder)
        val fmiSilamGlobal = FmiSilamGlobalAqiService(okHttpClient)
        val googleWeatherNext = GoogleWeatherNextService(sharedConfig, okHttpClient, retrofitBuilder, ecmwfAifs)
        val googleMetNet = GoogleMetNetService(sharedConfig, okHttpClient, retrofitBuilder)
        val liveAqiConfig = LiveAqiConfigSource(ctx)
        val nasaGeosCf = NasaGeosCfAqiService(ctx, okHttpClient)
        val openMeteoEnsemble = OpenMeteoEnsembleService(ctx, retrofitBuilder, ensembleCacheStore)
        val panahonAtmo = PanahonAtmoService(ctx, okHttpClient, converterFactory, callAdapterFactory)
        val fallbackConfig = PersonalFallbackConfigSource(WeatherFallbackStore(ctx))

        return PersonalSourcesBundle(
            ecmwfAifs = ecmwfAifs,
            fmiSilamGlobal = fmiSilamGlobal,
            googleWeatherNext = googleWeatherNext,
            googleMetNet = googleMetNet,
            liveAqiConfig = liveAqiConfig,
            nasaGeosCf = nasaGeosCf,
            openMeteoEnsemble = openMeteoEnsemble,
            panahonAtmo = panahonAtmo,
            fallbackConfig = fallbackConfig
        )
    }

    private fun createSourceManager(ctx: Context, bundle: PersonalSourcesBundle): SourceManager {
        val constructor = SourceManager::class.java.constructors.single()
        val realByClass = mapOf<Class<*>, Any>(
            Context::class.java to ctx,
            EcmwfAifsService::class.java to bundle.ecmwfAifs,
            FmiSilamGlobalAqiService::class.java to bundle.fmiSilamGlobal,
            GoogleWeatherNextService::class.java to bundle.googleWeatherNext,
            GoogleMetNetService::class.java to bundle.googleMetNet,
            LiveAqiConfigSource::class.java to bundle.liveAqiConfig,
            NasaGeosCfAqiService::class.java to bundle.nasaGeosCf,
            OpenMeteoEnsembleService::class.java to bundle.openMeteoEnsemble,
            PanahonAtmoService::class.java to bundle.panahonAtmo,
            PersonalFallbackConfigSource::class.java to bundle.fallbackConfig
        )
        val args = constructor.parameterTypes.mapIndexed { index, paramType ->
            realByClass[paramType] ?: run {
                val mock = mockkClass(paramType.kotlin, relaxed = true)
                val sourceId = "upstream_mock_$index"
                val sourceName = "Upstream Mock $index"
                if (mock is Source) {
                    every { mock.id } returns sourceId
                    every { mock.name } returns sourceName
                }
                mock
            }
        }.toTypedArray()

        return constructor.newInstance(*args) as SourceManager
    }

    private fun createMockSharedPreferences(backing: MutableMap<String, String?>): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true) {
            every { putString(any(), any()) } answers {
                backing[firstArg()] = secondArg()
                this@mockk
            }
        }
        return mockk<SharedPreferences>(relaxed = true) {
            every { getString(any(), any()) } answers {
                backing[firstArg()] ?: secondArg()
            }
            every { edit() } returns editor
        }
    }

    private fun resetSettingsManagerSingleton() {
        val field = SettingsManager::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }
}
