import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';

const android = 'composeApp/src/androidMain';
const common = 'composeApp/src/commonMain/kotlin/com/nuvio/app';
const runtime = 'composeApp/src/fullCommonMain/kotlin/com/nuvio/app/features/plugins/runtime';
const base = 'android-phone/app/src/main/java/org/nuviotrlns/phone';

function once(source, from, to) {
  const at = source.indexOf(from);
  if (at < 0 || source.indexOf(from, at + from.length) !== -1) {
    throw new Error('Sabitlenmiş Nuvio Mobile kaynağında beklenen bağlantı noktası yok.');
  }
  return source.slice(0, at) + to + source.slice(at + from.length);
}

// The legacy application desugars Java records in a single module. The newer
// Kotlin Multiplatform library and APK are desugared separately on Android.
function androidValue(source, name, fields, inline = true) {
  const signature = fields.map(([type, field]) => `${type} ${field}`).join(', ');
  const state = fields.map(([type, field]) => `        private final ${type} ${field};`).join('\n');
  const assign = fields.map(([, field]) => `            this.${field} = ${field};`).join('\n');
  const access = fields.map(([type, field]) => `        ${type} ${field}() { return ${field}; }`).join('\n');
  const header = `    static final class ${name} {\n${state}\n\n        ${name}(${signature}) {\n${assign}\n        }\n\n${access}`;
  return once(source, `    record ${name}(${signature}) {${inline ? '}' : ''}`, header + (inline ? '\n    }' : ''));
}

export function prepareProduction({ root, target, git }) {
  const generated = new Set();
  function write(path, value) {
    generated.add(path);
    const out = resolve(target, path);
    mkdirSync(dirname(out), { recursive: true });
    writeFileSync(out, value + '\n');
  }
  function edit(path, ...changes) {
    const previous = git('show', 'HEAD:' + path).replace(/\r\n/g, '\n');
    write(path, changes.reduce((source, [from, to]) => once(source, from, to), previous));
  }
  function copy(path, from) {
    generated.add(path);
    const out = resolve(target, path);
    mkdirSync(dirname(out), { recursive: true });
    copyFileSync(resolve(root, from), out);
  }

  edit('androidApp/build.gradle.kts',
    ['applicationId = "com.nuvio.app"', 'applicationId = "org.nuviotrlns.phone"'],
    ['minSdk = libs.versions.android.minSdk.get().toInt()', 'minSdk = 26'],
    ['versionCode = releaseAppVersionCode', 'versionCode = if (providers.gradleProperty("nuviotrlns.upgradeTest").orNull == "true") 101 else 14'],
    ['versionName = releaseAppVersionName', 'versionName = "0.2.1"'],
    ['onVariants(selector().withBuildType("debug")) { variant ->\n        variant.applicationId.set("com.nuviodebug.com")',
      'onVariants(selector().withBuildType("debug")) { variant ->\n        variant.applicationId.set(if (providers.gradleProperty("nuviotrlns.upgradeTest").orNull == "true") "org.nuviotrlns.phone" else "org.nuviotrlns.phone.acceptance")'],
    ['    signingConfigs {', `    if (buildsReleaseApks) {
        check(providers.gradleProperty("nuviotrlns.localUpgradeCandidate").orNull == "true" &&
            providers.gradleProperty("nuviotrlns.upgradeTest").orNull != "true") {
            "Yerel geçiş paketi için nuviotrlns.localUpgradeCandidate kullanın."
        }
    }

    signingConfigs {`],
    ['            isEnable = buildsReleaseApks', '            isEnable = false'],
    ['            signingConfig = signingConfigs.getByName("release")',
      '            signingConfig = null // sign-upgrade.ps1 verifies and signs outside Gradle']);
  edit(`${android}/res/values/strings.xml`,
    ['<string name="app_name">Nuvio</string>', '<string name="app_name">NuvioTRlns</string>']);
  edit('androidApp/src/main/AndroidManifest.xml',
    ['android:usesCleartextTraffic="true"', 'android:usesCleartextTraffic="false"'],
    ['        <meta-data\n            android:name="io.sentry.auto-init"',
      '        <service android:name="org.nuviotrlns.phone.MobileProviderService" android:isolatedProcess="true" android:exported="false" />\n        <meta-data\n            android:name="io.sentry.auto-init"']);
  edit(`${android}/res/xml/network_security_config.xml`,
    ['cleartextTrafficPermitted="true"', 'cleartextTrafficPermitted="false"']);
  edit('composeApp/src/androidFull/kotlin/com/nuvio/app/core/build/AppFeaturePolicy.android.kt',
    ['p2pEnabled: Boolean = true', 'p2pEnabled: Boolean = false'],
    ['inAppUpdaterEnabled: Boolean = true', 'inAppUpdaterEnabled: Boolean = false']);
  edit('composeApp/build.gradle.kts',
    ['        namespace = "com.nuvio.app"', '        namespace = "com.nuvio.app"\n        withJava()'],
    ['        minSdk = libs.versions.android.minSdk.get().toInt()', '        minSdk = 26'],
    ['jvmTarget.set(JvmTarget.JVM_11)', 'jvmTarget.set(JvmTarget.JVM_17)']);
  edit(`${android}/kotlin/com/nuvio/app/MainActivity.kt`,
    ['        setContent {\n            App()\n        }',
      '        org.nuviotrlns.phone.MobileProviderBoundary.install(applicationContext)\n        org.nuviotrlns.phone.MobileFamilyIdentity.install(applicationContext)\n        setContent {\n            org.nuviotrlns.phone.MobileFamilyGate(applicationContext, org.nuviotrlns.phone.FAMILY_WORKER_ORIGIN)\n        }']);
  edit(`${common}/features/addons/AddonHttpClient.kt`,
    ['    if (forceRefresh) {', `    if (url.startsWith("https://${'\${FamilyAddonTransport.HOST}'}/")) {
        checkNotNull(FamilyAddonTransport.load) { "Aile kataloğu oturumu kapalı." }(url)
    } else if (forceRefresh) {`]);
  write(`${common}/features/addons/FamilyAddonTransport.kt`,
    `package com.nuvio.app.features.addons

internal object FamilyAddonTransport {
    const val HOST = "nuviotrlns-family.invalid"
    const val MANIFEST = "https://$HOST/manifest.json"
    @Volatile var load: (suspend (String) -> String)? = null
}`);
  edit(`${common}/features/details/MetaDetailsRepository.kt`,
    ['import com.nuvio.app.features.addons.fetchAddonResponseText',
      'import com.nuvio.app.features.addons.fetchAddonResponseText\nimport com.nuvio.app.features.addons.FamilyAddonTransport'],
    ['            enriched\n        } catch (e: Throwable) {\n            if (e is CancellationException) throw e\n            log.e(e) { "Failed to fetch/parse meta',
      `            if (manifest.transportUrl == FamilyAddonTransport.MANIFEST) {
                enriched.copy(name = result.name, description = result.description, language = result.language ?: enriched.language)
            } else enriched
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            log.e(e) { "Failed to fetch/parse meta`]);
  edit(`${common}/features/addons/AddonRepository.kt`,
    ['    fun initialize() {', `    internal fun setFamilyAddonActive(active: Boolean) {
        _uiState.update { state ->
            val existing = state.addons.any { it.manifestUrl == FamilyAddonTransport.MANIFEST }
            when {
                active && !existing -> state.copy(addons = listOf(ManagedAddon(FamilyAddonTransport.MANIFEST)) + state.addons)
                !active && existing -> state.copy(addons = state.addons.filterNot { it.manifestUrl == FamilyAddonTransport.MANIFEST })
                else -> state
            }
        }
        if (active) refreshAddon(FamilyAddonTransport.MANIFEST)
        else activeRefreshJobs.remove(FamilyAddonTransport.MANIFEST)?.cancel()
    }

    fun initialize() {`],
    ['        val storedUrls = dedupeManifestUrls(AddonStorage.loadInstalledAddonUrls(currentProfileId))',
      `        val local = AddonStorage.loadInstalledAddonUrls(currentProfileId).filterNot { it == FamilyAddonTransport.MANIFEST }
        val family = if (FamilyAddonTransport.load != null) listOf(FamilyAddonTransport.MANIFEST) else emptyList()
        val storedUrls = dedupeManifestUrls(family + local)`],
    ['            val urls = rowsByUrl.keys.toList()', `            val family = if (FamilyAddonTransport.load != null) listOf(FamilyAddonTransport.MANIFEST) else emptyList()
            val urls = family + rowsByUrl.keys.filterNot { it == FamilyAddonTransport.MANIFEST }`],
    ['    suspend fun addAddon(rawUrl: String): AddAddonResult {',
      `    internal fun restorePrimaryAddon(rawUrl: String, enabled: Boolean): Boolean {
        initialize()
        check(currentProfileId == 1)
        val url = try { normalizeManifestUrl(rawUrl) } catch (_: IllegalArgumentException) { return false }
        if (url == FamilyAddonTransport.MANIFEST) return false
        _uiState.update { state ->
            val rows = state.addons
            val updated = if (rows.any { it.manifestUrl == url }) {
                rows.map { if (it.manifestUrl == url) it.copy(enabled = enabled) else it }
            } else rows + ManagedAddon(manifestUrl = url, enabled = enabled)
            state.copy(addons = updated)
        }
        persist()
        if (enabled) refreshAddon(url)
        return true
    }

    suspend fun addAddon(rawUrl: String): AddAddonResult {`],
    [`        val manifest = try {
            withContext(Dispatchers.Default) {
                val payload = fetchAddonResponseText(manifestUrl)
                AddonManifestParser.parse(
                    manifestUrl = manifestUrl,
                    payload = payload,
                )
            }
        } catch (error: Throwable) {
            return AddAddonResult.Error(error.message ?: getString(Res.string.addon_load_manifest_failed))
        }`, `        val payload = try {
            withContext(Dispatchers.Default) { fetchAddonResponseText(manifestUrl) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return AddAddonResult.Error("Eklenti manifesti ağ üzerinden alınamadı.")
        }
        val manifest = try {
            withContext(Dispatchers.Default) { AddonManifestParser.parse(manifestUrl, payload) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            return AddAddonResult.Error("Yanıt geçerli bir Stremio eklenti manifesti içermiyor.")
        } catch (_: IllegalStateException) {
            return AddAddonResult.Error("Yanıt geçerli bir Stremio eklenti manifesti içermiyor.")
        }`],
    ['    fun removeAddon(manifestUrl: String) {\n        if (isUsingPrimaryAddonsFromSecondaryProfile()) return',
      '    fun removeAddon(manifestUrl: String) {\n        if (manifestUrl == FamilyAddonTransport.MANIFEST || isUsingPrimaryAddonsFromSecondaryProfile()) return'],
    ['    fun setAddonEnabled(manifestUrl: String, enabled: Boolean) {\n        if (isUsingPrimaryAddonsFromSecondaryProfile()) return',
      '    fun setAddonEnabled(manifestUrl: String, enabled: Boolean) {\n        if (manifestUrl == FamilyAddonTransport.MANIFEST || isUsingPrimaryAddonsFromSecondaryProfile()) return'],
    ['        val addons = _uiState.value.addons\n            .distinctBy',
      '        val addons = _uiState.value.addons\n            .filterNot { it.manifestUrl == FamilyAddonTransport.MANIFEST }\n            .distinctBy'],
    ['        val addons = _uiState.value.addons\n        AddonStorage.saveInstalledAddonUrls',
      '        val addons = _uiState.value.addons.filterNot { it.manifestUrl == FamilyAddonTransport.MANIFEST }\n        AddonStorage.saveInstalledAddonUrls']);
  edit(`${common}/features/profiles/ProfileRepository.kt`,
    ['    fun selectProfile(profileIndex: Int) {',
      `    internal fun activateFamilyProfile(profile: NuvioProfile) {
        _state.value = ProfileState(profiles = listOf(profile), activeProfile = profile, isLoaded = true)
        selectProfile(profile.profileIndex)
    }

    fun selectProfile(profileIndex: Int) {`]);
  edit(`${common}/features/watchprogress/WatchProgressRepository.kt`,
    ['    fun flushPlaybackProgress(', `    internal var familyCheckpoint: ((WatchProgressPlaybackSession, PlayerPlaybackSnapshot) -> Unit)? = null

    fun flushPlaybackProgress(`],
    ['        upsert(session = session, snapshot = snapshot, persist = true, syncRemote = syncRemote)\n    }\n\n    fun applyExternalProgress',
      '        upsert(session = session, snapshot = snapshot, persist = true, syncRemote = syncRemote)\n        if (syncRemote) familyCheckpoint?.invoke(session, snapshot)\n    }\n\n    fun applyExternalProgress']);
  edit(`${common}/features/player/SubtitleRepository.kt`,
    ['import kotlinx.coroutines.launch', 'import kotlinx.coroutines.launch\nimport kotlinx.coroutines.async\nimport kotlinx.coroutines.supervisorScope'],
    ['    private var activeFetchJob: Job? = null', `    @Volatile internal var familyTracks: (suspend (String, String, SubtitleRequestExtras?) -> List<AddonSubtitle>)? = null
    private var activeFetchJob: Job? = null`],
    ['        val requests = addonSubtitleRequests(type, videoId, extras)\n        if (requests.isEmpty()) {', '        val requests = mappedAddonSubtitleRequests(type, videoId, extras)\n        val family = familyTracks\n        if (requests.isEmpty() && family == null) {'],
    ['        _loadingProgress.value = SubtitleLoadingProgress(total = requests.size)\n        loadAddonSubtitles(requests) { request, subtitles ->\n            _addonSubtitles.update { it + subtitles }\n            _loadingProgress.update { progress ->\n                progress?.copy(completed = progress.completed + 1, addonName = request.addonName)\n            }\n        }',
      `        _loadingProgress.value = SubtitleLoadingProgress(total = requests.size + if (family == null) 0 else 1)
        supervisorScope {
            val privateTracks = async { family?.invoke(type, videoId, extras).orEmpty() }
            loadAddonSubtitles(requests) { request, subtitles ->
                _addonSubtitles.update { it + subtitles }
                _loadingProgress.update { progress ->
                    progress?.copy(completed = progress.completed + 1, addonName = request.addonName)
                }
            }
            val resolved = privateTracks.await()
            _addonSubtitles.update { (resolved + it).distinctBy(AddonSubtitle::url) }
            if (family != null) _loadingProgress.update { it?.copy(completed = it.completed + 1, addonName = "NuvioTRlns") }
        }`]);
  edit(`${common}/features/player/AddonSubtitleLoader.kt`,
    ['import com.nuvio.app.features.streams.StreamBehaviorHints',
      'import com.nuvio.app.features.streams.StreamBehaviorHints\nimport com.nuvio.app.features.streams.FamilyMediaIds'],
    ['    extras: SubtitleRequestExtras? = null,\n): List<SubtitleAddonRequest> {',
      '    extras: SubtitleRequestExtras? = null,\n    alternateVideoId: String? = null,\n): List<SubtitleAddonRequest> {'],
    [`        if (manifest.resources.none { resource ->
                (resource.name.equals("subtitles", true) || resource.name.equals("subtitle", true)) &&
                    resource.supportsSubtitleType(requestType, videoId)
            }) return@mapNotNull null
        SubtitleAddonRequest(
            url = buildSubtitleRequestUrl(manifest.transportUrl, requestType, videoId, extras),`,
      `        val supported = (listOfNotNull(videoId, alternateVideoId)).firstOrNull { candidate ->
            manifest.resources.any { resource ->
                (resource.name.equals("subtitles", true) || resource.name.equals("subtitle", true)) &&
                    resource.supportsSubtitleType(requestType, candidate)
            }
        } ?: return@mapNotNull null
        SubtitleAddonRequest(
            url = buildSubtitleRequestUrl(manifest.transportUrl, requestType, supported, extras),`],
    ['internal suspend fun loadAddonSubtitles(', `internal suspend fun mappedAddonSubtitleRequests(
    type: String, videoId: String, extras: SubtitleRequestExtras?,
): List<SubtitleAddonRequest> {
    val direct = addonSubtitleRequests(type, videoId, extras)
    val lookup = FamilyMediaIds.alternate ?: return direct
    val identity = Regex("(tt[0-9]{7,12}|tmdb:[1-9][0-9]{0,9})(?::([0-9]{1,3}):([1-9][0-9]{0,3}))?")
        .matchEntire(videoId) ?: return direct
    val (base, season, episode) = identity.destructured
    val suffix = videoId.removePrefix(base)
    val alternatePrefix = if (base.startsWith("tt")) "tmdb:1" else "tt0000000"
    // Look up an alternate ID only if another installed manifest accepts that ID family.
    if (addonSubtitleRequests(type, videoId, extras, alternatePrefix + suffix).size <= direct.size) return direct
    val paired = lookup(videoId, canonicalSubtitleType(type), season.toIntOrNull(), episode.toIntOrNull()) ?: return direct
    return addonSubtitleRequests(type, videoId, extras, paired)
}

internal suspend fun loadAddonSubtitles(`]);
  edit(`${common}/features/player/PlayerScreenRuntimeEffects.kt`,
    ['PlayerTrackPreferenceStorage.loadSubtitleDelayMs(playbackSession.videoId) ?: 0',
      'PlayerTrackPreferenceStorage.loadSubtitleDelayMs(playbackSession.videoId) ?: FamilySubtitleDefaults.delay']);
  edit(`${common}/features/library/LibraryRepository.kt`,
    ['            sections = sections,\n            isLoaded = localSnapshot.hasLoaded,', `            sections = listOf(
                LibrarySection("family-favorites", "Favoriler", items.filter { "family-favorites" in it.listKeys }),
                LibrarySection("family-watchlist", "İzleme listem", items.filter { "family-watchlist" in it.listKeys }),
            ).filter { it.items.isNotEmpty() } + sections,
            isLoaded = localSnapshot.hasLoaded,`]);
  write(`${common}/features/player/FamilySubtitleDefaults.kt`,
    `package com.nuvio.app.features.player

internal object FamilySubtitleDefaults {
    var delay: Int = 0
    @Volatile var readPrivateTrack: (suspend (String, Int) -> String?)? = null
}`);
  edit(`${common}/features/autosync/AutoSyncSubtitleHttp.kt`,
    ['import com.nuvio.app.features.addons.RawHttpResponse', 'import com.nuvio.app.features.addons.RawHttpResponse\nimport com.nuvio.app.features.player.FamilySubtitleDefaults'],
    ['        val requestHeaders = headers.filterKeys', `        FamilySubtitleDefaults.readPrivateTrack?.invoke(url, maxResponseBodyBytes)?.let { body ->
            return RawHttpResponse(status = 200, statusText = "OK", url = url, body = body, headers = emptyMap())
        }
        val requestHeaders = headers.filterKeys`]);
  edit(`${android}/kotlin/com/nuvio/app/features/player/PlayerSidecarSubtitles.kt`,
    ['import com.nuvio.app.features.addons.httpGetTextWithHeaders',
      'import com.nuvio.app.features.autosync.AutomaticSubtitleSync'],
    ['                    httpGetTextWithHeaders(url = url, headers = headers)',
      '                    AutomaticSubtitleSync.downloadSubtitleBody(url, headers)']);

  const fetchFile = `${runtime}/network/FetchBridge.kt`;
  const originalFetch = git('show', 'HEAD:' + fetchFile).replace(/\r\n/g, '\n');
  edit(fetchFile,
    ['internal class FetchBridge : HostModule {', 'internal class FetchBridge(private val broker: (String, String, String, String, String, Boolean) -> String) : HostModule {'],
    ['import com.nuvio.app.features.addons.httpRequestRaw\n', ''],
    ['performNativeFetch(url, method, headersJson, bodyKind, body, followRedirects)', 'broker(url, method, headersJson, bodyKind, body, followRedirects)'],
    ['log.e(t) { "Fetch bridge error for $method $url" }', 'log.w { "Provider fetch failed" }'],
    ['JsonPrimitive(t.message ?: "Fetch failed")', 'JsonPrimitive("Fetch failed")'],
    [originalFetch.slice(originalFetch.indexOf('    private suspend fun performNativeFetch(')), '}']);
  const host = `${runtime}/host/HostFunctions.kt`;
  edit(host,
    ['TmdbSettingsRepository.effectiveApiKey()', '""'],
    ...Object.entries({ log: 'd', debug: 'd', warn: 'w', error: 'e', info: 'i' }).map(([name, level]) => [
      `function("${name}") { args ->\n                log.${level} { "Plugin:$scraperId \${args.joinToString(" ") { it?.toString() ?: "null" }}" }\n                null`,
      `function("${name}") { _ ->\n                null`,
    ]));

  edit(`${runtime}/PluginRuntime.kt`,
    ['internal object PluginRuntime {', `internal object PluginRuntime {
    @Volatile internal var boundary: (suspend (String, String, String, String, Int?, Int?, String) -> String)? = null
    @Volatile internal var repositoryText: (suspend (String, Boolean) -> String)? = null
    @Volatile internal var familyTmdbId: (suspend (String, String, Int?, Int?) -> String?)? = null
    @Volatile internal var validateStreams: ((List<PluginRuntimeResult>) -> List<PluginRuntimeResult>)? = null`],
    [`                        executePluginInternal(
                            code = code,
                            tmdbId = tmdbId,
                            mediaType = mediaType,
                            season = season,
                            episode = episode,
                            scraperId = scraperId,
                            scraperSettings = scraperSettingsMap,
                        )`,
      `                        val run = checkNotNull(boundary) { "Isolated plugin process is unavailable" }
                        val rows = parseJsonResults(run(code, scraperId, tmdbId, mediaType, season, episode, JsonObject(scraperSettingsMap).toString()))
                        checkNotNull(validateStreams)(rows)`],
    [`    suspend fun getPluginSettingsLayout(
        code: String,
        scraperId: String,
    ): String? = scraperSemaphore.withPermit {`,
      `    suspend fun getPluginSettingsLayout(code: String, scraperId: String): String? =
        checkNotNull(boundary)(code, scraperId, "", "", null, null, "{}")

    internal suspend fun getIsolatedSettingsLayout(
        code: String,
        scraperId: String,
        fetch: (String, String, String, String, String, Boolean) -> String,
    ): String? = scraperSemaphore.withPermit {`],
    ['FetchBridge().register(this)', 'FetchBridge(fetch).register(this)'],
    ['private suspend fun executePluginInternal(', 'internal suspend fun executePluginInternal('],
    ['        scraperSettings: Map<String, JsonElement>,\n    ): List<PluginRuntimeResult> {',
      '        settingsJson: String,\n        fetch: (String, String, String, String, String, Boolean) -> String,\n    ): String {'],
    ['        val settingsJson = JsonObject(scraperSettings).toString()\n', ''],
    ['addModule(FetchBridge())', 'addModule(FetchBridge(fetch))'],
    ['return parseJsonResults(deferred.await())', 'return deferred.await()']);
  edit('composeApp/src/fullCommonMain/kotlin/com/nuvio/app/features/plugins/PluginRepository.kt',
    ['val payload = httpGetText(manifestUrl)', 'val payload = checkNotNull(PluginRuntime.repositoryText)(manifestUrl, true)'],
    ['            val manifest = PluginManifestParser.parse(payload)', `            val manifest = try {
                PluginManifestParser.parse(payload)
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("Yanıt geçerli bir Nuvio sağlayıcı deposu manifesti içermiyor.")
            }`],
    ['val code = httpGetText(codeUrl)', 'val code = checkNotNull(PluginRuntime.repositoryText)(codeUrl, false)'],
    ['val resolvedTmdbId = resolvePluginTmdbId(', 'val resolvedTmdbId = PluginRuntime.familyTmdbId?.invoke(tmdbId, mediaType, season, episode) ?: resolvePluginTmdbId(']);
  edit(`${common}/features/streams/PlaybackAvailability.kt`,
    ['it.manifest?.supportsStream(type, videoId)', 'it.manifest?.supportsStreamWithFamilyPair(type, videoId)']);
  edit(`${common}/features/streams/StreamParser.kt`,
    ['        }\n    }\n\n    private fun JsonObject.string', `        }.filterNot { row ->
            row.isTorrentStream || row.isDirectDebridStream || row.infoHash != null ||
                row.url?.substringBefore('?')?.endsWith(".torrent", ignoreCase = true) == true ||
                row.externalUrl?.substringBefore('?')?.endsWith(".torrent", ignoreCase = true) == true
        }
    }

    private fun JsonObject.string`]);
  edit(`${common}/features/streams/StreamsRepository.kt`,
    ['if (!manifest.supportsStream(type, videoId))', 'if (!manifest.supportsStreamWithFamilyPair(type, videoId))']);
  edit(`${common}/features/player/PlayerStreamsRepository.kt`,
    ['import com.nuvio.app.features.streams.supportsStream\n', 'import com.nuvio.app.features.streams.supportsStreamWithFamilyPair\n'],
    ['if (!manifest.supportsStream(type, videoId))', 'if (!manifest.supportsStreamWithFamilyPair(type, videoId))']);
  edit(`${common}/features/streams/StreamSearchSessions.kt`,
    ['import kotlinx.coroutines.coroutineScope', 'import kotlinx.coroutines.async\nimport kotlinx.coroutines.coroutineScope'],
    ['    targets.streamAddons.forEach { addon ->\n        launch {',
      `    val alternate = if (targets.streamAddons.any { !it.manifest.supportsStream(targets.type, targets.videoId) }) {
        async { FamilyMediaIds.alternate?.invoke(targets.videoId, targets.type, targets.season, targets.episode) }
    } else null
    targets.streamAddons.forEach { addon ->
        launch {
            val videoId = if (addon.manifest.supportsStream(targets.type, targets.videoId)) targets.videoId
                else alternate?.await()?.takeIf { addon.manifest.supportsStream(targets.type, it) }
            if (videoId == null) {
                onCompletion(StreamLoadCompletion.Addon(AddonStreamGroup(addon.addonName, addon.addonId, emptyList())))
                return@launch
            }`],
    ['                id = targets.videoId,', '                id = videoId,']);
  copy(`${common}/features/streams/FamilyMediaIds.kt`, 'android-mobile/FamilyMediaIds.kt');

  for (const name of ['EndpointPolicy', 'ProviderSearchControl', 'HttpJson']) {
    copy(`${android}/java/org/nuviotrlns/phone/${name}.java`, `${base}/${name}.java`);
  }
  copy(`${android}/java/org/nuviotrlns/phone/ProviderParcel.java`, 'android-mobile/ProviderParcel.java');
  const legacySource = (path) => readFileSync(resolve(root, base, path), 'utf8').replace(/\r\n/g, '\n');
  write(`${android}/java/org/nuviotrlns/phone/ProviderHttp.java`,
    androidValue(legacySource('ProviderHttp.java'), 'Asset', [['URI', 'url'], ['String', 'text']]));
  const familySync = [
    ['Resume', [['long', 'position'], ['int', 'revision']]],
    ['RepoSnapshot', [['int', 'revision'], ['JSONArray', 'rows']]],
    ['ProviderChoices', [['int', 'revision'], ['Map<String, Boolean>', 'values']]],
    ['PlaybackPreferences', [['int', 'revision'], ['String', 'audio'], ['String', 'selection'], ['Boolean', 'autoSync'], ['Integer', 'delay']]],
  ].reduce((source, [name, fields]) => androidValue(source, name, fields), legacySource('FamilySync.java'));
  write(`${android}/java/org/nuviotrlns/phone/FamilySync.java`, once(familySync,
    '    List<String> watching() throws Exception {', `    JSONArray continueRows() throws Exception {
        flush();
        return remote("continue", null);
    }

    List<String> favoritesForMigration() throws Exception {
        var keys = new ArrayList<String>();
        String after = "";
        while (true) {
            JSONArray page = authorized("read", new JSONObject().put("scope", "favorites").put("after", after))
                    .getJSONArray("items");
            if (page.length() == 0) return keys;
            for (int i = 0; i < page.length(); i++) {
                JSONObject row = page.getJSONObject(i);
                String item = row.getString("item_key");
                if (!row.isNull("value")) keys.add(item);
            }
            String last = page.getJSONObject(page.length() - 1).getString("item_key");
            if (last.equals(after)) throw new java.io.IOException("Favori sayfalaması ilerlemedi.");
            after = last;
        }
    }

    List<String> watching() throws Exception {`));
  write(`${android}/java/org/nuviotrlns/phone/LinkVault.java`,
    once(legacySource('LinkVault.java'), 'prefs.edit().remove(slot).apply(); return "";', 'return "";'));
  const familyApi = [
    ['Login', [['FamilyApi', 'api'], ['String', 'token'], ['JSONObject', 'sync']]],
    ['Subtitle', [['URI', 'uri'], ['String', 'label'], ['boolean', 'automatic']]],
    ['Stream', [['URI', 'uri'], ['String', 'title'], ['String', 'filename'], ['String', 'hash'], ['long', 'size'], ['String', 'provider'], ['String', 'mime']], false],
  ].reduce((source, [name, fields, inline]) => androidValue(source, name, fields, inline), legacySource('FamilyApi.java'));
  write(`${android}/java/org/nuviotrlns/phone/FamilyApi.java`, [
    ['    private final NativeFamilyApi nativeFamily;\n', ''],
    ['        nativeFamily = new NativeFamilyApi(origin);\n', ''],
    ['    void prepareNative() {\n        try { nativeFamily.install(); } catch (Exception unavailable) { }\n    }\n\n', ''],
    ['return family.isEmpty() ? nativeFamily.streams(type, id, suffix, title) : family;', 'return family;'],
  ].reduce((source, [from, to]) => once(source, from, to), familyApi));
  copy(`${android}/java/org/nuviotrlns/repos/RepoList.java`, 'android-shared/RepoList.java');
  const worker = (process.env.NUVIOTRLNS_FAMILY_ORIGIN ?? '').trim().replace(/\/$/, '');
  if (worker && !/^https:\/\/[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/.test(worker)) {
    throw new Error('Android aile origin ayarı yalnızca ortak HTTPS Worker kökeni olabilir.');
  }
  write(`${android}/kotlin/org/nuviotrlns/phone/MobileFamilyConfiguration.kt`,
    `package org.nuviotrlns.phone\n\ninternal const val FAMILY_WORKER_ORIGIN = ${JSON.stringify(worker)}`);
  for (const name of ['MobileProviderBoundary', 'MobileFamilyIdentity', 'MobileRepoMigration', 'MobileFamilyGate', 'MobileFamilyProgress', 'MobileFamilyProfileData', 'MobileFamilySubtitles', 'MobileFamilyCatalog']) {
    copy(`${android}/kotlin/org/nuviotrlns/phone/${name}.kt`, `android-mobile/${name}.kt`);
  }
  copy('androidApp/src/androidTest/kotlin/org/nuviotrlns/phone/MobileProductionTest.kt', 'android-mobile/MobileProductionTest.kt');
  copy('androidApp/src/androidTest/kotlin/org/nuviotrlns/phone/MobileTrackPlaybackTest.kt', 'android-mobile/MobileTrackPlaybackTest.kt');
  const unexpected = [
    ...git('diff', 'HEAD', '--name-only').split('\n'),
    ...git('ls-files', '--others', '--exclude-standard').split('\n'),
  ].filter(path => path && !generated.has(path));
  if (unexpected.length) throw new Error('Üretim kaynak kopyasında üretilmemiş değişiklikler var.');
}
