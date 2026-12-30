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
        settings.put(DeckData.TAG_CATALOGUE, JSONArray(DeckData.tagCatalogue(context)).toString())
        settings.put(DeckData.NAV_TAG_CATALOGUE, JSONArray(DeckData.tagCatalogue(context, true)).toString())

        val imageMap = JSONObject()
        val imageFiles = linkedMapOf<String, File>()
        val audioMap = JSONObject()
        collectImages(settings, "playlists", "music", imageMap, imageFiles)
        collectAudioFiles(context, settings, audioMap, imageFiles)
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
        // Playlists may contain many large audio files. Stage entries on disk, not in RAM.
        val staging = File(context.cacheDir, "coccinelle-restore-" + java.util.UUID.randomUUID()).apply {
            require(mkdirs()) { "Impossible de préparer la restauration." }
        }
        try {
            val entries = linkedMapOf<String, File>()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(!entry.isDirectory && !entry.name.startsWith("/") && !entry.name.contains("..")) { "Archive invalide : chemin non autorisé." }
                    require(entry.name == MANIFEST || entry.name == SETTINGS || entry.name.startsWith("images/") || entry.name.startsWith("files/audio/")) { "Archive invalide : fichier inattendu." }
                    require(!entries.containsKey(entry.name) && entries.size < 10_000) { "Archive invalide : fichier en double ou trop de fichiers." }
                    val file = File.createTempFile("entry-", ".tmp", staging)
                    val metadata = entry.name == MANIFEST || entry.name == SETTINGS
                    file.outputStream().buffered().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            total += count
                            if (metadata) require(total <= 16L * 1024 * 1024) { "Métadonnées de sauvegarde trop volumineuses." }
                            out.write(buffer, 0, count)
                        }
                    }
                    entries[entry.name] = file
                    zip.closeEntry()
                }
            }
            val manifest = JSONObject(entries[MANIFEST]?.readText(Charsets.UTF_8) ?: throw IllegalArgumentException("Le fichier manifest.json est absent."))
            require(manifest.optString("format") == "coccinelle-backup") { "Ce fichier n'est pas une sauvegarde Coccinelle." }
            require(manifest.optInt("schemaVersion", -1) == BACKUP_VERSION) { "Version de sauvegarde non prise en charge." }
            val settings = JSONObject(entries[SETTINGS]?.readText(Charsets.UTF_8) ?: throw IllegalArgumentException("Le fichier settings.json est absent."))
            val imageMap = manifest.optJSONObject("imageMap") ?: JSONObject()
            val audioMap = manifest.optJSONObject("audioMap") ?: JSONObject()

            val safety = File(context.cacheDir, "coccinelle-before-restore.zip")
            FileOutputStream(safety).use { export(context, it) }
            val created = mutableListOf<File>()
            fun restorePaths(map: JSONObject, prefix: String, root: File): JSONObject {
                root.mkdirs()
                val result = JSONObject()
                val keys = map.keys()
                while (keys.hasNext()) {
                    val oldPath = keys.next()
                    val archivePath = map.optString(oldPath)
                    require(archivePath.startsWith(prefix)) { "Archive invalide : référence inattendue." }
                    val staged = requireNotNull(entries[archivePath]) { "Archive invalide : un fichier annoncé est absent." }
                    val fileName = archivePath.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(70)
                    val target = File.createTempFile("restored-", "-$fileName", root)
                    created.add(target)
                    staged.inputStream().buffered().use { source -> target.outputStream().buffered().use { source.copyTo(it) } }
                    result.put(oldPath, target.absolutePath)
                }
                return result
            }
            try {
                val images = restorePaths(imageMap, "images/", File(context.filesDir, "images"))
                remapImages(settings, "playlists", images)
                remapImages(settings, "destination_library", images)
                val audio = restorePaths(audioMap, "files/audio/", File(context.filesDir, "audio"))
                remapField(settings, "playlists", "localAudioPath", audio)
                remapAudioLists(settings, audio)
                applySettings(context, settings)
            } catch (error: Exception) {
                created.forEach { it.delete() }
                throw error
            }
        } finally { staging.deleteRecursively() }
    }

    private fun applySettings(context: Context, settings: JSONObject) {
        // Older backups do not encode tags. Keep current tags for matching IDs; an explicit
        // tag array in a newer archive (including empty) is authoritative.
        val existingTags = DeckData.playlists(context).associate { it.id to it.tags }
        val existingFamilies = DeckData.playlists(context).associate { it.id to it.familyOverride }
        val imported = runCatching { JSONArray(settings.optString("playlists", "[]")) }.getOrNull()
        if (imported != null) {
            for (i in 0 until imported.length()) {
                val entry = imported.optJSONObject(i) ?: continue
                if (!entry.has("tags")) entry.put("tags", JSONArray(existingTags[entry.optString("id")].orEmpty()))
                if (!entry.has("familyOverride")) entry.put("familyOverride", existingFamilies[entry.optString("id")].orEmpty())
                else entry.put("familyOverride", familyOverrideKey(entry.optString("familyOverride")))
            }
            settings.put("playlists", imported.toString())
        }
        val importedTags = imported?.let { a -> (0 until a.length()).flatMap { i -> a.optJSONObject(i)?.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } }.orEmpty() } }.orEmpty()
        settings.put(DeckData.TAG_CATALOGUE, JSONArray(mergeTags(DeckData.tagCatalogue(context), parseTagCatalogue(settings.optString(DeckData.TAG_CATALOGUE, "[]")), importedTags)).toString())
        val previousNavTags = DeckData.destinations(context).associate { it.id to it.tags }
        val nav = runCatching { JSONArray(settings.optString("destination_library", "[]")) }.getOrNull()
        val navTags = mutableListOf<String>()
        if (nav != null) {
            for (i in 0 until nav.length()) {
                val entry = nav.optJSONObject(i) ?: continue
                if (!entry.has("tags")) entry.put("tags", JSONArray(previousNavTags[entry.optString("id")].orEmpty()))
                entry.optJSONArray("tags")?.let { a -> for (j in 0 until a.length()) navTags.add(a.optString(j)) }
            }
            settings.put("destination_library", nav.toString())
        }
        settings.put(DeckData.NAV_TAG_CATALOGUE, JSONArray(mergeTags(DeckData.tagCatalogue(context, true), parseTagCatalogue(settings.optString(DeckData.NAV_TAG_CATALOGUE, "[]")), navTags)).toString())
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


    private fun collectAudioFiles(context: Context, settings: JSONObject, pathMap: JSONObject, files: MutableMap<String, File>) {
        val array = runCatching { JSONArray(settings.optString("playlists", "[]")) }.getOrNull() ?: return
        val root = File(context.filesDir, "audio").canonicalFile
        fun collect(path: String) {
            if (path.isBlank() || pathMap.has(path)) return
            val file = File(path).canonicalFile
            if (!file.path.startsWith(root.path + File.separator) || !file.isFile) return
            val archivePath = "files/audio/${pathMap.length()}_${file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
            pathMap.put(path, archivePath)
            files[archivePath] = file
        }
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            collect(item.optString("localAudioPath"))
            item.optJSONArray("localAudioPaths")?.let { paths -> for (j in 0 until paths.length()) collect(paths.optString(j)) }
        }
    }

    private fun remapAudioLists(settings: JSONObject, paths: JSONObject) {
        val array = runCatching { JSONArray(settings.optString("playlists", "[]")) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val old = item.optJSONArray("localAudioPaths") ?: continue
            val remapped = JSONArray()
            for (j in 0 until old.length()) {
                val path = old.optString(j)
                val replacement = paths.optString(path)
                // Preserve a missing item's position/name without retaining an unsafe absolute path.
                if (replacement.isNotBlank()) remapped.put(replacement)
                else if (path.isNotBlank()) remapped.put("missing-audio:" + File(path).name.removePrefix("missing-audio:"))
            }
            item.put("localAudioPaths", remapped)
        }
        settings.put("playlists", array.toString())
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
