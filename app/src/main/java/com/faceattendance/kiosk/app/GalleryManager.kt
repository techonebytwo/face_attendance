package com.faceattendance.kiosk.app

import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.domain.recognition.TemplateMatcher
import com.faceattendance.kiosk.ml.ModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

data class GalleryInfo(val employees: Int, val templates: Int, val staleTemplates: Int, val modelVersion: String)

/** Owns the single in-memory TemplateMatcher; decrypted embeddings never leave process memory. */
@Singleton
class GalleryManager @Inject constructor(
    private val employees: EmployeeRepository,
    private val models: ModelProvider,
) {
    val matcher = TemplateMatcher()
    private val mutex = Mutex()
    private val _info = MutableStateFlow(GalleryInfo(0, 0, 0, ""))
    val info: StateFlow<GalleryInfo> = _info

    suspend fun reload() = mutex.withLock {
        val version = models.embedding?.version ?: return@withLock
        val gallery = employees.loadGallery(version)
        matcher.setGallery(gallery)
        _info.value = GalleryInfo(matcher.size(), matcher.templateCount(), employees.staleTemplateCount(version), version)
    }
}
