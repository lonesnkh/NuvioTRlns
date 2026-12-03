/* NuvioTRlns changes, 2026. SPDX-License-Identifier: GPL-3.0-only */
package com.nuvio.tv.core.family

import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@EntryPoint
@InstallIn(SingletonComponent::class)
interface FamilyNativePlugins {
    fun pluginManager(): PluginManager
    fun playerSettings(): PlayerSettingsDataStore
}

private val presetMutex = Mutex()

internal fun refreshFamilyNativePreset(activity: ComponentActivity) {
    activity.lifecycleScope.launch {
        presetMutex.withLock {
            val settings = activity.getSharedPreferences("family_account", 0)
            if (settings.getString("account", "").isNullOrEmpty()) return@withLock
            val origin = FamilyEndpoint.origin(settings.getString("origin", "").orEmpty()) ?: return@withLock
            if (!Regex("https://[a-z0-9-]+\\.[a-z0-9-]+\\.workers\\.dev").matches(origin)) return@withLock
            val now = System.currentTimeMillis()
            val dependencies = EntryPointAccessors.fromApplication(activity.applicationContext, FamilyNativePlugins::class.java)
            val manager = dependencies.pluginManager()
            FamilyRepoSync.applyRemote(activity, manager, dependencies.playerSettings(), settings, origin)
            val key = "nativePresetAfter:" + origin
            val next = settings.getLong(key, 0)
            if (next > now && next - now <= 24 * 60 * 60_000L) return@withLock
            val url = origin + "/native/v1/manifest.json"
            val existing = manager.repositories.first().firstOrNull { it.url.trimEnd('/') == url }
            val result = if (existing == null) manager.addRepository(url).isSuccess
                else manager.refreshRepository(existing.id).isSuccess
            val cooldown = if (result) 24 * 60 * 60_000L else 60 * 60_000L
            settings.edit().putLong(key, now + cooldown).apply()
        }
    }
}
