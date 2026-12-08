package com.idimus.sevenui

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import java.text.Collator

/** Stored as an Int in settings, so the order of entries must not change. */
enum class SortMode { CUSTOM, NAME, COLOR, CATEGORY, INSTALLED }

/** Color groups in the order they appear on the Apps screen. */
enum class ColorGroup { BLACK, WHITE, RED, ORANGE, BROWN, YELLOW, GREEN, TEAL, BLUE, PURPLE, PINK }

/** [hue] and [shade] describe the dominant color only; [purity] is its share of all colored pixels. */
data class IconColor(
    val group: ColorGroup,
    val lightness: Float,
    val hue: Float = 0f,
    val shade: Float = 0f,
    val purity: Float = 1f,
)

/** A one-shot offer to revert the last change, shown briefly at the bottom of the screen. */
class UndoOffer(val message: Int, val action: () -> Unit)

object DrawerSort {
    private val collator: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }

    /**
     * Main color of an icon. Colored pixels decide when there are enough of them, so a white
     * icon with a red logo counts as red; mostly neutral icons count as black or white.
     */
    fun iconColor(bitmap: Bitmap): IconColor {
        val small = Bitmap.createScaledBitmap(bitmap.copy(Bitmap.Config.ARGB_8888, false), 32, 32, true)
        val weights = FloatArray(ColorGroup.entries.size)
        val hsv = FloatArray(3)
        var opaque = 0
        var colored = 0
        var valueSum = 0f
        for (y in 0 until 32) for (x in 0 until 32) {
            val px = small.getPixel(x, y)
            if ((px ushr 24) < 128) continue
            opaque++
            android.graphics.Color.colorToHSV(px, hsv)
            valueSum += hsv[2]
            if (hsv[1] >= 0.25f && hsv[2] >= 0.2f) {
                colored++
                weights[hueGroup(hsv).ordinal] += hsv[1] * hsv[2]
            }
        }
        if (opaque == 0) return IconColor(ColorGroup.WHITE, 1f)
        val lightness = valueSum / opaque
        // Low, because many icons are a white disc with a thin colored glyph.
        if (colored < opaque * 0.12f) {
            return IconColor(if (lightness < 0.4f) ColorGroup.BLACK else ColorGroup.WHITE, lightness)
        }
        val best = weights.indices.maxBy { weights[it] }
        // Second pass over the winning group only, so a red logo on a blue badge does not skew the hue.
        var hueSum = 0f
        var shadeSum = 0f
        var w = 0f
        for (y in 0 until 32) for (x in 0 until 32) {
            val px = small.getPixel(x, y)
            if ((px ushr 24) < 128) continue
            android.graphics.Color.colorToHSV(px, hsv)
            if (hsv[1] < 0.25f || hsv[2] < 0.2f || hueGroup(hsv).ordinal != best) continue
            val pw = hsv[1] * hsv[2]
            // Reds straddle 0 degrees; shift the top end down so they average correctly.
            hueSum += (if (hsv[0] >= 345f) hsv[0] - 360f else hsv[0]) * pw
            shadeSum += hsv[2] * pw
            w += pw
        }
        val purity = weights[best] / weights.sum()
        return IconColor(ColorGroup.entries[best], lightness, hueSum / w, shadeSum / w, purity)
    }

    private fun hueGroup(hsv: FloatArray): ColorGroup {
        val h = hsv[0]
        return when {
            h < 12f || h >= 345f -> ColorGroup.RED
            // Dark oranges and tans read as brown, not orange.
            h < 40f -> if (hsv[2] < 0.65f) ColorGroup.BROWN else ColorGroup.ORANGE
            h < 70f -> ColorGroup.YELLOW
            h < 165f -> ColorGroup.GREEN
            h < 195f -> ColorGroup.TEAL
            h < 255f -> ColorGroup.BLUE
            h < 290f -> ColorGroup.PURPLE
            else -> ColorGroup.PINK
        }
    }

    /** Folder colors are picked from [FOLDER_COLORS]; index 0 is the neutral default. */
    private fun folderGroup(color: Int) = when (color) {
        1 -> ColorGroup.BLUE
        2 -> ColorGroup.GREEN
        3 -> ColorGroup.ORANGE
        4 -> ColorGroup.RED
        else -> ColorGroup.WHITE
    }

    private val categoryOrder = listOf(
        ApplicationInfo.CATEGORY_GAME, ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO,
        ApplicationInfo.CATEGORY_IMAGE, ApplicationInfo.CATEGORY_SOCIAL, ApplicationInfo.CATEGORY_NEWS,
        ApplicationInfo.CATEGORY_MAPS, ApplicationInfo.CATEGORY_PRODUCTIVITY, 8, // CATEGORY_ACCESSIBILITY, API 31
    )

    private fun categoryRank(e: AppEntry): Int {
        val i = categoryOrder.indexOf(e.info.applicationInfo.category)
        return if (i < 0) categoryOrder.size else i
    }

    class Input(
        val apps: Map<String, AppEntry>,
        val folders: Map<String, Folder>,
        val colorOf: (String) -> IconColor,
    )

    private fun label(input: Input, key: String) = input.apps[key]?.label.orEmpty()

    /** Apps in the order [mode] puts them, used both for the Apps screen and inside folders. */
    fun sortApps(mode: SortMode, keys: List<String>, input: Input): List<String> = when (mode) {
        SortMode.CUSTOM -> keys
        SortMode.NAME -> keys.sortedWith { a, b -> collator.compare(label(input, a), label(input, b)) }
        SortMode.COLOR -> keys.sortedWith(
            // Single-color icons first, then multicolor ones, each run graded by hue and shade,
            // so neighbouring icons look alike instead of alternating.
            compareBy<String> { input.colorOf(it).group.ordinal }
                .thenBy { if (input.colorOf(it).purity >= 0.75f) 0 else 1 }
                .thenBy { (input.colorOf(it).hue / 8f).toInt() }
                .thenByDescending { input.colorOf(it).shade }
                .thenByDescending { input.colorOf(it).lightness }
                .thenComparator { a, b -> collator.compare(label(input, a), label(input, b)) },
        )
        SortMode.CATEGORY -> keys.sortedWith(
            compareBy<String> { input.apps[it]?.let(::categoryRank) ?: categoryOrder.size }
                .thenComparator { a, b -> collator.compare(label(input, a), label(input, b)) },
        )
        SortMode.INSTALLED -> keys.sortedByDescending { input.apps[it]?.info?.firstInstallTime ?: 0L }
    }

    /**
     * The Apps screen's keys as groups in display order; with page breaks each group starts on
     * a new page. Folders come first, except in color order, where each joins its color group.
     */
    fun groups(mode: SortMode, keys: List<String>, input: Input): List<List<String>> {
        val folders = keys.filter(::isFolderKey)
        val apps = sortApps(mode, keys.filterNot(::isFolderKey), input)
        return when (mode) {
            SortMode.CUSTOM -> listOf(keys)
            SortMode.NAME -> {
                // Named folders alphabetically, then unnamed ones (blank or the default name) in their current order.
                val (named, unnamed) = folders.partition {
                    val name = input.folders[folderId(it)]?.name.orEmpty()
                    name.isNotBlank() && name != DEFAULT_FOLDER_NAME
                }
                val byName = named.sortedWith { a, b ->
                    collator.compare(input.folders[folderId(a)]?.name.orEmpty(), input.folders[folderId(b)]?.name.orEmpty())
                }
                listOf(byName + unnamed + apps)
            }
            SortMode.COLOR -> ColorGroup.entries.map { g ->
                folders.filter { folderGroup(input.folders[folderId(it)]?.color ?: 0) == g } +
                    apps.filter { input.colorOf(it).group == g }
            }.filter { it.isNotEmpty() }
            SortMode.CATEGORY -> (listOf(folders) + apps.groupBy { input.apps[it]?.let(::categoryRank) ?: categoryOrder.size }
                .toSortedMap().values).filter { it.isNotEmpty() }
            SortMode.INSTALLED -> listOf(folders + apps)
        }
    }

    fun arrange(groups: List<List<String>>, pageBreaks: Boolean, pageSize: Int): List<List<String>> {
        val pages = if (pageBreaks) groups.flatMap { it.chunked(pageSize) } else groups.flatten().chunked(pageSize)
        return pages.ifEmpty { listOf(emptyList()) }
    }

    // Saved custom order, kept as plain strings so Backup carries it: one key per line,
    // a blank line between pages; folders as "id|key|key" lines.
    fun encodePages(pages: List<List<String>>) = pages.joinToString("\n\n") { it.joinToString("\n") }

    fun decodePages(s: String): List<List<String>> =
        if (s.isBlank()) emptyList() else s.split("\n\n").map { p -> p.split('\n').filter { it.isNotEmpty() } }

    fun encodeFolders(folders: Map<String, List<String>>) =
        folders.entries.joinToString("\n") { (id, items) -> (listOf(id) + items).joinToString("|") }

    fun decodeFolders(s: String): Map<String, List<String>> =
        s.split('\n').filter { it.isNotBlank() }.associate { line ->
            val parts = line.split('|')
            parts[0] to parts.drop(1)
        }
}
