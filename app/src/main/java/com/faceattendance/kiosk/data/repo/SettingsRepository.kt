package com.faceattendance.kiosk.data.repo

import com.faceattendance.kiosk.data.db.AppSettingEntity
import com.faceattendance.kiosk.data.db.SettingDao
import com.faceattendance.kiosk.domain.model.KioskSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(private val dao: SettingDao) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _settings = MutableStateFlow(KioskSettings())
    val settings: StateFlow<KioskSettings> = _settings

    suspend fun load(): KioskSettings {
        val raw = dao.get(KEY_SETTINGS)
        val s = raw?.let { runCatching { json.decodeFromString(KioskSettings.serializer(), it) }.getOrNull() } ?: KioskSettings()
        _settings.value = s.validated()
        return _settings.value
    }

    suspend fun save(s: KioskSettings): KioskSettings {
        val v = s.validated()
        dao.put(AppSettingEntity(KEY_SETTINGS, json.encodeToString(KioskSettings.serializer(), v)))
        _settings.value = v
        return v
    }

    suspend fun get(key: String): String? = dao.get(key)
    suspend fun put(key: String, value: String) = dao.put(AppSettingEntity(key, value))
    suspend fun remove(key: String) = dao.delete(key)

    companion object {
        const val KEY_SETTINGS = "kiosk_settings"
        const val KEY_ADMIN_PIN = "admin_pin_hash"
        const val KEY_ADMIN_FAILURES = "admin_pin_failures"
        const val KEY_CLOCK_CHECKPOINT = "clock_checkpoint"
        const val KEY_CLOCK_SUSPECT = "clock_suspect_since"
        const val KEY_LAST_BACKUP = "last_backup_utc"
        const val KEY_LAST_BACKUP_ERROR = "last_backup_error"
        const val KEY_BACKUP_PASSWORD_WRAPPED = "backup_password_wrapped"
        const val KEY_BACKUP_TREE_URI = "backup_tree_uri"
        const val KEY_LAST_PURGE = "last_purge_utc"
    }
}
