package com.idimus.sevenui

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * One place in the side panel: an app, or a folder when [folder] is set ([key] is then
 * "folder:<id>"). These folders belong to the panel alone; Home and the Apps screen never see them.
 */
data class EdgeEntry(val key: String, val folder: Folder? = null) {
    val apps get() = folder?.items ?: listOf(key)

    /** One line: the bare app key, as before folders existed, or JSON, which escapes line breaks in the name. */
    fun encode(): String = if (folder == null) key else JSONObject()
        .put("key", key).put("name", folder.name).put("items", JSONArray(folder.items)).toString()

    companion object {
        fun decode(line: String): EdgeEntry? {
            if (!line.startsWith("{")) return EdgeEntry(line)
            return try {
                val o = JSONObject(line)
                val items = o.getJSONArray("items")
                EdgeEntry(o.getString("key"), Folder(o.getString("name"), (0 until items.length()).map(items::getString)))
            } catch (_: JSONException) {
                null
            }
        }
    }
}

/** Puts [key] in the place of [target]; the icons between them shift by one. */
fun List<EdgeEntry>.moved(key: String, target: String): List<EdgeEntry> {
    val from = indexOfFirst { it.key == key }
    val to = indexOfFirst { it.key == target }
    if (from < 0 || to < 0) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** Drops the app [key] onto [target]: into that folder, or into a new one together with that app. */
fun List<EdgeEntry>.merged(key: String, target: String): List<EdgeEntry> = filter { it.key != key }.map { e ->
    when {
        e.key != target -> e
        e.folder != null -> e.copy(folder = e.folder.copy(items = e.folder.items + key))
        else -> EdgeEntry(FOLDER_PREFIX + System.nanoTime().toString(36), Folder(DEFAULT_FOLDER_NAME, listOf(e.key, key)))
    }
}

/** Replaces a folder's apps. A folder of one turns back into that app, an empty one goes away. */
fun List<EdgeEntry>.withItems(folderKey: String, items: List<String>): List<EdgeEntry> = mapNotNull { e ->
    when {
        e.key != folderKey || e.folder == null -> e
        items.size > 1 -> e.copy(folder = e.folder.copy(items = items))
        else -> items.firstOrNull()?.let { EdgeEntry(it) }
    }
}

/** The folder's apps with [key] in the place of [target]. */
fun shiftInFolder(folder: EdgeEntry, key: String, target: String): List<String> =
    folder.apps.map { EdgeEntry(it) }.moved(key, target).map { it.key }

/** Takes [app] out of the folder and puts it right after it. */
fun List<EdgeEntry>.movedOut(folderKey: String, app: String): List<EdgeEntry> {
    val at = indexOfFirst { it.key == folderKey }
    val folder = getOrNull(at)?.folder ?: return this
    val withApp = toMutableList().apply { add(at + 1, EdgeEntry(app)) }
    return withApp.withItems(folderKey, folder.items - app)
}
