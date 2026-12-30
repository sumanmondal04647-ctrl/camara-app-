package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.camera.FilterCatalog
import com.example.camera.LutParseResult
import com.example.camera.LutParser
import com.example.domain.model.CubeLut3D
import com.example.domain.model.LutCategory
import com.example.domain.model.LutMetadata
import com.example.domain.model.LutTargetScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID

sealed class LutImportResult {
    data class Success(val metadata: LutMetadata) : LutImportResult()
    data class Failure(val errorMessage: String) : LutImportResult()
}

class LutRepository(private val context: Context) {

    private val lutsDir: File by lazy {
        File(context.filesDir, "custom_luts").apply { mkdirs() }
    }
    private val cache = mutableMapOf<String, CubeLut3D>()

    suspend fun loadAllLuts(): List<LutMetadata> = withContext(Dispatchers.IO) {
        val custom = loadCustomLutMetadata()
        FilterCatalog.builtInLuts + custom
    }

    suspend fun loadLutData(id: String): CubeLut3D? = withContext(Dispatchers.IO) {
        cache[id]?.let { return@withContext it }

        FilterCatalog.buildBuiltInLutData(id)?.let {
            cache[id] = it
            return@withContext it
        }

        val custom = loadCustomLutMetadata().firstOrNull { it.id == id } ?: return@withContext null
        val path = custom.localFilePath ?: return@withContext null
        val file = File(path)
        if (!file.exists()) return@withContext null

        val parsed = FileInputStream(file).use { LutParser.parseCubeStream(it, custom.name) }
        if (parsed is LutParseResult.Success) {
            cache[id] = parsed.lut
            parsed.lut
        } else null
    }

    suspend fun importCubeLut(
        uri: Uri,
        targetScope: LutTargetScope,
        category: LutCategory = LutCategory.CREATIVE
    ): LutImportResult = withContext(Dispatchers.IO) {
        val displayName = resolveFileName(uri) ?: "Custom_LUT.cube"
        if (!displayName.endsWith(".cube", ignoreCase = true)) {
            return@withContext LutImportResult.Failure("Unsupported file type. Please select a valid .cube 3D LUT file.")
        }

        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            return@withContext LutImportResult.Failure("Unable to open selected file: ${e.message}")
        } ?: return@withContext LutImportResult.Failure("Could not read selected .cube file.")

        val fallbackTitle = displayName.substringBeforeLast(".")
        val parseResult = input.use { LutParser.parseCubeStream(it, fallbackTitle) }
        when (parseResult) {
            is LutParseResult.Error -> LutImportResult.Failure(parseResult.message)
            is LutParseResult.Success -> {
                val lut = parseResult.lut
                val id = "custom_${targetScope.name.lowercase()}_${UUID.randomUUID().toString().take(8)}"
                val file = File(lutsDir, "$id.cube")
                file.writeText(LutParser.serializeCube(lut))

                val meta = LutMetadata(
                    id = id,
                    name = lut.title.take(40),
                    category = category,
                    targetScope = targetScope,
                    isBuiltIn = false,
                    inputProfileNote = if (targetScope == LutTargetScope.VIDEO) {
                        "Imported 3D LUT (${lut.size}^3) for Video"
                    } else {
                        "Imported 3D LUT (${lut.size}^3) for Photo"
                    },
                    localFilePath = file.absolutePath,
                    size = lut.size
                )
                saveCustomMetadataEntry(meta)
                cache[id] = lut
                LutImportResult.Success(meta)
            }
        }
    }

    suspend fun deleteCustomLut(id: String) = withContext(Dispatchers.IO) {
        val list = loadCustomLutMetadata().filterNot { it.id == id }
        writeCustomLutIndex(list)
        File(lutsDir, "$id.cube").delete()
        cache.remove(id)
    }

    private fun loadCustomLutMetadata(): List<LutMetadata> {
        val indexFile = File(lutsDir, "index.tsv")
        if (!indexFile.exists()) return emptyList()
        return indexFile.readLines().mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size < 6) return@mapNotNull null
            val id = parts[0]
            val name = parts[1]
            val cat = runCatching { LutCategory.valueOf(parts[2]) }.getOrDefault(LutCategory.CREATIVE)
            val scope = runCatching { LutTargetScope.valueOf(parts[3]) }.getOrDefault(LutTargetScope.PHOTO)
            val size = parts[4].toIntOrNull() ?: 17
            val path = parts[5]
            if (!File(path).exists()) return@mapNotNull null
            LutMetadata(
                id = id,
                name = name,
                category = cat,
                targetScope = scope,
                isBuiltIn = false,
                inputProfileNote = "Custom ${size}x${size}x${size} .cube LUT",
                localFilePath = path,
                size = size
            )
        }
    }

    private fun saveCustomMetadataEntry(meta: LutMetadata) {
        val existing = loadCustomLutMetadata().filterNot { it.id == meta.id } + meta
        writeCustomLutIndex(existing)
    }

    private fun writeCustomLutIndex(list: List<LutMetadata>) {
        val indexFile = File(lutsDir, "index.tsv")
        val content = list.joinToString("\n") { m ->
            listOf(
                m.id,
                m.name.replace("\t", " "),
                m.category.name,
                m.targetScope.name,
                m.size.toString(),
                m.localFilePath ?: ""
            ).joinToString("\t")
        }
        indexFile.writeText(content)
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }
}
