package com.fundamentalanalysis.app.data.macro

import android.content.Context
import com.fundamentalanalysis.app.BuildConfig
import com.fundamentalanalysis.app.data.remote.DatasetApi
import com.fundamentalanalysis.app.data.remote.dto.MacroDto
import com.fundamentalanalysis.app.data.remote.dto.toDomain
import com.fundamentalanalysis.app.di.IoDispatcher
import com.fundamentalanalysis.app.domain.model.MacroData
import com.fundamentalanalysis.app.domain.model.MacroResult
import com.fundamentalanalysis.app.domain.repository.MacroRepository
import com.fundamentalanalysis.app.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** macro.json published next to the dataset (…/shared-data/macro/), derived from the manifest URL. */
internal fun macroUrl(manifestUrl: String): String? {
    val v5 = manifestUrl.trim().substringBeforeLast('/', "")
    val root = v5.substringBeforeLast('/', "")
    return if (root.isEmpty()) null else "$root/macro/macro.json"
}

/** Kept as a file in app storage (not the dataset database): it is small, optional and replaced whole. */
@Singleton
class MacroDataRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: DatasetApi,
    private val json: Json,
    private val settings: SettingsRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) : MacroRepository {
    private val file get() = File(context.filesDir, "macro/macro.json")
    private val cache = MutableStateFlow<MacroData?>(null)
    private var loaded = false
    private val mutex = Mutex()

    override fun observeEnabled(): Flow<Boolean> = settings.observeMacroEnabled()

    override fun observeMacro(): Flow<MacroData?> =
        combine(settings.observeMacroEnabled(), cache.onStart { load() }) { on, data -> if (on) data else null }

    private suspend fun load() = withContext(io) {
        mutex.withLock {
            if (loaded) return@withLock
            loaded = true
            cache.value = read()
        }
    }

    private fun read(): MacroData? = file.takeIf { it.exists() }?.let { f ->
        runCatching { json.decodeFromString<MacroDto>(f.readText()).toDomain(f.lastModified(), f.length()) }.getOrNull()
    }

    override suspend fun setEnabled(enabled: Boolean): MacroResult {
        settings.setMacroEnabled(enabled)
        return if (enabled) refresh() else withContext(io) {
            mutex.withLock {
                file.delete()
                cache.value = null
                loaded = true
            }
            MacroResult.Removed
        }
    }

    override suspend fun refresh(): MacroResult = withContext(io) {
        if (!settings.observeMacroEnabled().first()) return@withContext MacroResult.Removed
        val url = macroUrl(BuildConfig.MANIFEST_URL) ?: return@withContext MacroResult.NotConfigured
        load()
        val bytes = try {
            api.fetch(url, "no-cache").use { it.bytes() }
        } catch (e: Exception) {
            return@withContext MacroResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        val dto = try {
            json.decodeFromString<MacroDto>(bytes.decodeToString())
        } catch (e: Exception) {
            return@withContext MacroResult.Failed("unreadable macro data (${e.javaClass.simpleName})")
        }
        mutex.withLock {
            // The user may have turned it off while the download ran.
            if (!settings.observeMacroEnabled().first()) return@withContext MacroResult.Removed
            val current = cache.value
            if (current != null && current.version == dto.version) {
                file.setLastModified(System.currentTimeMillis())
                cache.value = current.copy(downloadedAtMillis = System.currentTimeMillis())
                return@withContext MacroResult.UpToDate
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "macro.json.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            cache.value = dto.toDomain(System.currentTimeMillis(), bytes.size.toLong())
        }
        MacroResult.Updated(dto.version)
    }

    override suspend fun refreshIfStale() {
        if (!settings.observeMacroEnabled().first()) return
        load()
        val checked = cache.value?.downloadedAtMillis
        if (checked == null || System.currentTimeMillis() - checked > STALE_MILLIS) refresh()
    }

    private companion object {
        const val STALE_MILLIS = 24L * 60 * 60 * 1000
    }
}
