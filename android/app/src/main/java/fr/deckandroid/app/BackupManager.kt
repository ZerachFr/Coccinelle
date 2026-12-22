package fr.deckandroid.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Versioned, self-contained backup of Coccinelle's local library and preferences.
 * The archive contains no Android-specific absolute image paths: those are remapped on restore.
 */
object BackupManager {
    private const val PREFS = "deck_local_v2"
    private const val BACKUP_VERSION = 1
    private const val MANIFEST = "manifest.json"
    private const val SETTINGS = "settings.json"

    fun export(context: Context, output: OutputStream) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val settings = JSONObject()
        prefs.all.forEach { (key, value) -> settings.put(key, value) }

        val imageMap = JSONObject()
        val imageFiles = linkedMapOf<String, File>()
        val audioMap = JSONObject()
        collectImages(settings, "playlists", "music", imageMap, imageFiles)
        collectFiles(settings, "playlists", "localAudioPath", "audio", audioMap, imageFiles)
        collectImages(settings, "destination_library", "navigation", imageMap, imageFiles)

        val manifest = JSONObject()
            .put("format", "coccinelle-backup")
            .put("schemaVersion", BACKUP_VERSION)
            .put("appVersion", runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
            }.getOrDefault("unknown"))
            .put("createdAt", System.currentTimeMillis())
            .put("imageMap", imageMap)
            .put("audioMap", audioMap)

        ZipOutputStream(output.buffered()).use { zip ->
            putText(zip, MANIFEST, manifest.toString(2))
            putText(zip, SETTINGS, settings.toString(2))
            imageFiles.forEach { (archivePath, file) ->
                if (file.isFile) {
                    zip.putNextEntry(ZipEntry(archivePath))
                    file.inputStream().buffered().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            zip.finish()
        }
    }

    /**
     * Validates the complete archive before changing preferences. A safety copy of the
     * current state is written to cache first, so a failed restore never destroys the old data.
     */
    fun restore(context: Context, input: InputStream) {
        val buffered = input.buffered()
        buffered.mark(4)
        val prefix = ByteArray(4)
        var count = 0
        while (count < prefix.size) {
            val n = buffered.read(prefix, count, prefix.size - count)
            if (n < 0) break
            count += n
        }
        buffered.reset()
        val isZip = count == 4 && prefix[0] == 0x50.toByte() && prefix[1] == 0x4b.toByte() &&
            prefix[2] == 0x03.toByte() && prefix[3] == 0x04.toByte()
        if (isZip) restoreZip(context, buffered) else restoreLegacyJson(context, buffered)
    }

    private fun restoreLegacyJson(context: Context, input: InputStream) {
        // Legacy JSON embeds covers in Base64, so bound the in-memory document before decoding.
        val output = java.io.ByteArrayOutputStream()
        input.use { stream ->
            val bytes = ByteArray(8192)
            while (true) {
                val count = stream.read(bytes)
                if (count < 0) break
                require(output.size() + count <= 64 * 1024 * 1024) { "Sauvegarde JSON trop volumineuse. Aucune donnée n'a été remplacée." }
                output.write(bytes, 0, count)
            }
        }
        val converted = LegacyBackupParser.parse(output.toByteArray().toString(Charsets.UTF_8))
        // Check real image headers before writing files or replacing any preferences.
        converted.covers.values.forEach { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Une pochette de la sauvegarde JSON n'est pas une image valide." }
        }
        val safety = File(context.cacheDir, "coccinelle-before-restore.zip")
        FileOutputStream(safety).use { export(context, it) }

        // Old JSON backups had no themes or notebook: retain the active settings they never encoded.
        val settings = JSONObject()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.forEach { (key, value) -> settings.put(key, value) }
        val keys = converted.settings.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            settings.put(key, converted.settings.get(key))
        }
        val created = mutableListOf<File>()
        try {
            val restoredPaths = JSONObject()
            val root = File(context.filesDir, "covers").apply { mkdirs() }
            converted.covers.forEach { (token, bytes) ->
                val target = File.createTempFile("legacy-", ".jpg", root)
                created.add(target)
                target.writeBytes(bytes)
                restoredPaths.put(token, target.absolutePath)
            }
            remapImages(settings, "playlists", restoredPaths)
            remapImages(settings, "destination_library", restoredPaths)
            applySettings(context, settings)
        } catch (error: Exception) {
            created.forEach { it.delete() }
            throw error
        }
    }

    private fun restoreZip(context: Context, input: InputStream) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory && !entry.name.startsWith("/") && !entry.name.contains("..")) {
                    "Archive invalide : chemin non autorisé."
                }
                require(entry.name == MANIFEST || entry.name == SETTINGS || (entry.name.startsWith("images/") || entry.name.startsWith("files/audio/"))) {
                    "Archive invalide : fichier inattendu."
                }
                require(!entries.containsKey(entry.name)) { "Archive invalide : fichier en double." }
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val manifest = JSONObject(entries[MANIFEST]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("Le fichier manifest.json est absent."))
        require(manifest.optString("format") == "coccinelle-backup") { "Ce fichier n'est pas une sauvegarde Coccinelle." }
        require(manifest.optInt("schemaVersion", -1) == BACKUP_VERSION) { "Version de sauvegarde non prise en charge." }
        val settings = JSONObject(entries[SETTINGS]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("Le fichier settings.json est absent."))
        val imageMap = manifest.optJSONObject("imageMap") ?: JSONObject()
        val audioMap = manifest.optJSONObject("audioMap") ?: JSONObject()

        // Preserve the current installation before applying the validated archive.
        val safety = File(context.cacheDir, "coccinelle-before-restore.zip")
        FileOutputStream(safety).use { export(context, it) }

        val created = mutableListOf<File>()
        try {
            val restoredPaths = JSONObject()
            val imageRoot = File(context.filesDir, "images").apply { mkdirs() }
            val keys = imageMap.keys()
            while (keys.hasNext()) {
                val oldPath = keys.next()
                val archivePath = imageMap.optString(oldPath)
                require(archivePath.startsWith("images/")) { "Archive invalide : référence image inattendue." }
                val bytes = requireNotNull(entries[archivePath]) { "Archive invalide : une image annoncée est absente." }
                val fileName = archivePath.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(70)
                val target = File.createTempFile("restored-", "-$fileName", imageRoot)
                created.add(target)
                FileOutputStream(target).use { it.write(bytes) }
                restoredPaths.put(oldPath, target.absolutePath)
            }

            remapImages(settings, "playlists", restoredPaths)
            remapImages(settings, "destination_library", restoredPaths)

            val restoredAudio = JSONObject()
            val audioRoot = File(context.filesDir, "audio").apply { mkdirs() }
            val audioKeys = audioMap.keys()
            while (audioKeys.hasNext()) {
                val oldPath = audioKeys.next()
                val archivePath = audioMap.optString(oldPath)
                require(archivePath.startsWith("files/audio/")) { "Archive invalide : référence audio inattendue." }
                val bytes = requireNotNull(entries[archivePath]) { "Archive invalide : un fichier audio annoncé est absent." }
                val fileName = archivePath.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(70)
                val target = File.createTempFile("restored-", "-$fileName", audioRoot)
                created.add(target)
                FileOutputStream(target).use { it.write(bytes) }
                restoredAudio.put(oldPath, target.absolutePath)
            }
            remapField(settings, "playlists", "localAudioPath", restoredAudio)
            applySettings(context, settings)
        } catch (error: Exception) {
            // New files use unique names; no original cover or audio file is overwritten.
            created.forEach { it.delete() }
            throw error
        }
    }

    private fun applySettings(context: Context, settings: JSONObject) {
        // Restoring an older archive must never discard the active improvement notebook.
        // Keep both texts when they genuinely differ; repeated restores of the same text are idempotent.
        val currentNotes = DeckData.improvementNotes(context)
        val restoredNotes = settings.optString(DeckData.IMPROVEMENT_NOTES, "")
        settings.put(DeckData.IMPROVEMENT_NOTES, mergeImprovementNotes(currentNotes, restoredNotes))

        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val original = preferences.all.toMap()
        val editor = preferences.edit().clear()
        val settingKeys = settings.keys()
        while (settingKeys.hasNext()) {
            val key = settingKeys.next()
            when (val value = settings.get(key)) {
                JSONObject.NULL -> Unit
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Double -> editor.putFloat(key, value.toFloat())
                else -> editor.putString(key, value.toString())
            }
        }
        if (!editor.commit()) {
            val rollback = preferences.edit().clear()
            original.forEach { (key, value) ->
                when (value) {
                    is String -> rollback.putString(key, value)
                    is Boolean -> rollback.putBoolean(key, value)
                    is Int -> rollback.putInt(key, value)
                    is Long -> rollback.putLong(key, value)
                    is Float -> rollback.putFloat(key, value)
                    is Set<*> -> rollback.putStringSet(key, value.filterIsInstance<String>().toSet())
                    else -> Unit
                }
            }
            rollback.commit()
            throw IllegalStateException("Impossible d'enregistrer les données restaurées.")
        }
    }

    internal fun mergeImprovementNotes(current: String, restored: String): String = when {
        current.isBlank() -> restored
        restored.isBlank() || current.contains(restored) -> current
        restored.contains(current) -> restored
        else -> current + "\n\n--- Notes de la sauvegarde restaurée ---\n\n" + restored
    }

    private fun collectImages(
        settings: JSONObject,
        key: String,
        folder: String,
        imageMap: JSONObject,
        files: MutableMap<String, File>
    ) {
        val raw = settings.optString(key, "[]")
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val path = item.optString("imagePath")
            val file = path.takeIf { it.isNotBlank() }?.let(::File) ?: continue
            if (!file.isFile) continue
            val archivePath = "images/$folder/${i}_${file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
            imageMap.put(path, archivePath)
            files[archivePath] = file
        }
    }

    private fun remapImages(settings: JSONObject, key: String, paths: JSONObject) {
        val array = runCatching { JSONArray(settings.optString(key, "[]")) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val oldPath = item.optString("imagePath")
            if (oldPath.isNotBlank()) item.put("imagePath", paths.optString(oldPath, ""))
        }
        settings.put(key, array.toString())
    }


    private fun collectFiles(
        settings: JSONObject, key: String, field: String, folder: String,
        pathMap: JSONObject, files: MutableMap<String, File>
    ) {
        val array = runCatching { JSONArray(settings.optString(key, "[]")) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val path = item.optString(field)
            val file = path.takeIf { it.isNotBlank() }?.let(::File) ?: continue
            if (!file.isFile) continue
            val archivePath = "files/$folder/${i}_${file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
            pathMap.put(path, archivePath)
            files[archivePath] = file
        }
    }

    private fun remapField(settings: JSONObject, key: String, field: String, paths: JSONObject) {
        val array = runCatching { JSONArray(settings.optString(key, "[]")) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val oldPath = item.optString(field)
            if (oldPath.isNotBlank()) item.put(field, paths.optString(oldPath, ""))
        }
        settings.put(key, array.toString())
    }

    private fun putText(zip: ZipOutputStream, name: String, value: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}
