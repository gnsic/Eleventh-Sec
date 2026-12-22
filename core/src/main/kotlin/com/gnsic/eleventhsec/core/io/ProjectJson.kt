package com.gnsic.eleventhsec.core.io

import com.gnsic.eleventhsec.core.model.Project
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class ProjectFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Proje dosyasının JSON biçimi. */
object ProjectJson {
    private const val VERSION = 1

    @Serializable
    private data class ProjectFile(val version: Int, val project: Project)

    @Serializable
    private data class Header(val version: Int = 0)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(project: Project): String = json.encodeToString(ProjectFile(VERSION, project))

    fun decode(text: String): Project = try {
        val version = json.decodeFromString<Header>(text).version
        if (version > VERSION) throw ProjectFormatException("Proje daha yeni bir sürümle kaydedilmiş: $version")
        json.decodeFromString<ProjectFile>(text).project
    } catch (e: SerializationException) {
        throw ProjectFormatException("Proje dosyası okunamadı", e)
    } catch (e: IllegalArgumentException) {
        throw ProjectFormatException("Proje dosyası okunamadı", e)
    }
}
