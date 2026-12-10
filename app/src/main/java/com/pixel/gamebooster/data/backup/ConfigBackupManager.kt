package com.pixel.gamebooster.data.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import com.pixel.gamebooster.data.db.AppDatabase
import com.pixel.gamebooster.data.db.dao.GameProfileDao
import com.pixel.gamebooster.data.db.entity.GameProfileEntity
import com.pixel.gamebooster.data.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Exports and imports Pixel Game Booster configuration (global SharedPreferences and
 * per-game Room profiles) as a versioned JSON document via Storage Access Framework URIs.
 */
object ConfigBackupManager {
    private const val CURRENT_VERSION = 1
    private const val PREFS_NAME = "pixel_game_booster_prefs"

    private const val TYPE_BOOLEAN = "boolean"
    private const val TYPE_INT = "int"
    private const val TYPE_LONG = "long"
    private const val TYPE_FLOAT = "float"
    private const val TYPE_STRING = "string"
    private const val TYPE_STRING_SET = "string_set"

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    @Keep
    data class BackupPrefEntry(
        @SerializedName("type")
        val type: String,
        @SerializedName("booleanValue")
        val booleanValue: Boolean? = null,
        @SerializedName("longValue")
        val longValue: Long? = null,
        @SerializedName("floatValue")
        val floatValue: Float? = null,
        @SerializedName("stringValue")
        val stringValue: String? = null,
        @SerializedName("stringSetValue")
        val stringSetValue: List<String>? = null,
    )

    @Keep
    data class ConfigBackupPayload(
        @SerializedName("version")
        val version: Int = CURRENT_VERSION,
        @SerializedName("exportedAtMillis")
        val exportedAtMillis: Long = System.currentTimeMillis(),
        @SerializedName("preferences")
        val preferences: Map<String, BackupPrefEntry> = emptyMap(),
        @SerializedName("gameProfiles")
        val gameProfiles: List<GameProfileEntity> = emptyList(),
    )

    data class RestoreSummary(
        val preferencesCount: Int,
        val profilesCount: Int,
    )

    suspend fun exportToUri(context: Context, uri: Uri): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val dao = AppDatabase.getInstance(context).gameProfileDao()
            val (json, summary) = exportToJsonWithSummary(prefs, dao)
            val stream = context.contentResolver.openOutputStream(uri)
                ?: error("Unable to open output stream for backup URI")
            stream.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            summary
        }
    }

    suspend fun importFromUri(context: Context, uri: Uri): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open input stream for backup URI")
            val json = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val dao = AppDatabase.getInstance(context).gameProfileDao()
            val repo = SettingsRepository.getInstance(context)
            importFromJson(json, prefs, dao, repo)
        }
    }

    suspend fun exportToJson(
        prefs: SharedPreferences,
        dao: GameProfileDao,
    ): String = exportToJsonWithSummary(prefs, dao).first

    private suspend fun exportToJsonWithSummary(
        prefs: SharedPreferences,
        dao: GameProfileDao,
    ): Pair<String, RestoreSummary> {
        val entries = linkedMapOf<String, BackupPrefEntry>()
        for ((key, raw) in prefs.all) {
            val entry = when (raw) {
                is Boolean -> BackupPrefEntry(type = TYPE_BOOLEAN, booleanValue = raw)
                is Int -> BackupPrefEntry(type = TYPE_INT, longValue = raw.toLong())
                is Long -> BackupPrefEntry(type = TYPE_LONG, longValue = raw)
                is Float -> BackupPrefEntry(type = TYPE_FLOAT, floatValue = raw)
                is String -> BackupPrefEntry(type = TYPE_STRING, stringValue = raw)
                is Set<*> -> BackupPrefEntry(
                    type = TYPE_STRING_SET,
                    stringSetValue = raw.filterIsInstance<String>().sorted(),
                )
                else -> null
            }
            if (entry != null) {
                entries[key] = entry
            }
        }
        val profiles = dao.getAllProfiles()
        val payload = ConfigBackupPayload(
            version = CURRENT_VERSION,
            exportedAtMillis = System.currentTimeMillis(),
            preferences = entries,
            gameProfiles = profiles,
        )
        return gson.toJson(payload) to RestoreSummary(
            preferencesCount = entries.size,
            profilesCount = profiles.size,
        )
    }

    suspend fun importFromJson(
        json: String,
        prefs: SharedPreferences,
        dao: GameProfileDao,
        repo: SettingsRepository?,
    ): RestoreSummary {
        val payload = parsePayload(json)

        require(payload.version >= 1) { "Unsupported backup version: ${payload.version}" }

        val editor = prefs.edit().clear()
        var restoredPrefsCount = 0
        for ((key, entry) in payload.preferences) {
            when (entry.type) {
                TYPE_BOOLEAN -> entry.booleanValue?.let {
                    editor.putBoolean(key, it)
                    restoredPrefsCount++
                }
                TYPE_INT -> entry.longValue?.let {
                    editor.putInt(key, it.toInt())
                    restoredPrefsCount++
                }
                TYPE_LONG -> entry.longValue?.let {
                    editor.putLong(key, it)
                    restoredPrefsCount++
                }
                TYPE_FLOAT -> entry.floatValue?.let {
                    editor.putFloat(key, it)
                    restoredPrefsCount++
                }
                TYPE_STRING -> entry.stringValue?.let {
                    editor.putString(key, it)
                    restoredPrefsCount++
                }
                TYPE_STRING_SET -> entry.stringSetValue?.let {
                    editor.putStringSet(key, it.toSet())
                    restoredPrefsCount++
                }
            }
        }
        editor.commit()

        val validProfiles = payload.gameProfiles.filter { it.packageName.isNotBlank() }
        dao.deleteAllProfiles()
        if (validProfiles.isNotEmpty()) {
            dao.upsertProfiles(validProfiles)
        }
        repo?.reloadFromPrefs()

        return RestoreSummary(
            preferencesCount = restoredPrefsCount,
            profilesCount = validProfiles.size,
        )
    }

    private fun parsePayload(json: String): ConfigBackupPayload {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: error("Invalid backup JSON")

        // Standard un-obfuscated format
        if (root.has("preferences") || root.has("gameProfiles")) {
            val parsed = runCatching {
                gson.fromJson(json, ConfigBackupPayload::class.java)
            }.getOrNull() ?: error("Invalid backup JSON")
            return parsed.copy(
                preferences = parsed.preferences ?: emptyMap(),
                gameProfiles = parsed.gameProfiles ?: emptyList(),
            )
        }

        // Legacy R8-obfuscated format ("a"=exportedAtMillis, "b"=preferences, "c"=gameProfiles)
        if (root.has("b") || root.has("c")) {
            val prefsMap = linkedMapOf<String, BackupPrefEntry>()
            val prefsObj = root.optJSONObject("b")
            if (prefsObj != null) {
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = prefsObj.optJSONObject(key) ?: continue
                    val type = item.optString("a", "")
                    val entry = when (type) {
                        TYPE_BOOLEAN -> if (item.has("b")) BackupPrefEntry(type = type, booleanValue = item.optBoolean("b")) else null
                        TYPE_INT, TYPE_LONG -> if (item.has("c")) BackupPrefEntry(type = type, longValue = item.optLong("c")) else null
                        TYPE_FLOAT -> if (item.has("d")) BackupPrefEntry(type = type, floatValue = item.optDouble("d").toFloat()) else null
                        TYPE_STRING -> if (item.has("e")) BackupPrefEntry(type = type, stringValue = item.optString("e")) else null
                        TYPE_STRING_SET -> {
                            val arr = item.optJSONArray("f")
                            if (arr != null) {
                                val list = (0 until arr.length()).map { arr.optString(it) }
                                BackupPrefEntry(type = type, stringSetValue = list)
                            } else null
                        }
                        else -> null
                    }
                    if (entry != null) {
                        prefsMap[key] = entry
                    }
                }
            }

            val profilesList = mutableListOf<GameProfileEntity>()
            val profilesArr = root.optJSONArray("c")
            if (profilesArr != null) {
                for (i in 0 until profilesArr.length()) {
                    val profJson = profilesArr.optJSONObject(i)?.toString() ?: continue
                    runCatching {
                        gson.fromJson(profJson, GameProfileEntity::class.java)
                    }.getOrNull()?.let { profilesList.add(it) }
                }
            }

            return ConfigBackupPayload(
                version = CURRENT_VERSION,
                exportedAtMillis = root.optLong("a", System.currentTimeMillis()),
                preferences = prefsMap,
                gameProfiles = profilesList,
            )
        }

        error("Invalid backup JSON")
    }
}
