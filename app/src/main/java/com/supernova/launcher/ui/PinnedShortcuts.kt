package com.supernova.launcher.ui

import android.graphics.drawable.Drawable
import com.supernova.launcher.data.LaunchTarget
import com.supernova.launcher.runLogged
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// "Pinned shortcuts": the app shortcuts the user picked for the empty search
// window, shown there as icon+label pills in the user's order. Search itself
// still finds every app shortcut (Search app shortcuts); this list only says
// which ones wait in the empty window. Stored as one JSON pref
// (searchPinnedShortcuts). A pin whose app or shortcut is gone is skipped
// but kept, so it comes back with the app.
object PinnedShortcuts {

    class Pill(
        val label: String,
        val icon: Drawable?,
        val packageName: String,
        val shortcutId: String,
        val userSerial: Long
    )

    // target: the gesture LAUNCH_SHORTCUT payload, "pkg|shortcutId@serial".
    // label: the shortcut's name when it was pinned, for the settings list
    // once the shortcut itself can't be read.
    @Serializable
    data class Pin(val target: String, val label: String = "") {
        val packageName: String get() = LaunchTarget.split(target).first.substringBefore('|')
        val shortcutId: String get() = LaunchTarget.split(target).first.substringAfter('|', "")
        val userSerial: Long get() = LaunchTarget.split(target).second

        companion object {
            fun of(packageName: String, shortcutId: String, userSerial: Long, label: String) =
                Pin("$packageName|$shortcutId@$userSerial", label)
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String): List<Pin> =
        if (raw.isBlank()) {
            emptyList()
        } else {
            runLogged("read pinned shortcuts") {
                json.decodeFromString<List<Pin>>(raw)
            }.getOrDefault(emptyList()).filter { it.packageName.isNotEmpty() && it.shortcutId.isNotEmpty() }
        }

    fun encode(pins: List<Pin>): String = if (pins.isEmpty()) "" else json.encodeToString(pins)

    fun isPinned(raw: String, target: String): Boolean = decode(raw).any { it.target == target }

    // Pinned at the end, or unpinned if it already was.
    fun toggled(raw: String, pin: Pin): List<Pin> {
        val pins = decode(raw)
        return if (pins.any { it.target == pin.target }) pins.filterNot { it.target == pin.target } else pins + pin
    }

    // The pin at `index` moved one place up (by -1) or down (by 1).
    fun moved(pins: List<Pin>, index: Int, by: Int): List<Pin> {
        val to = index + by
        if (index !in pins.indices || to !in pins.indices) return pins
        return pins.toMutableList().apply { add(to, removeAt(index)) }
    }

    // The pins whose shortcut the app still publishes, as pills.
    fun pills(viewModel: LauncherViewModel, raw: String): List<Pill> {
        val catalog = viewModel.appCatalog()
        return decode(raw).mapNotNull { pin ->
            // A shortcut added to the home screen from inside its app is a
            // pinned one the app doesn't list, so the pinned ones count too.
            val shortcut = catalog.shortcutsFor(pin.packageName, pin.userSerial)
                .firstOrNull { it.id == pin.shortcutId } ?: return@mapNotNull null
            val appIcon = { catalog.mainActivityFor(pin.packageName, pin.userSerial)?.let(catalog::iconFor) }
            Pill(
                label = (shortcut.shortLabel ?: shortcut.longLabel ?: pin.label).toString(),
                icon = catalog.shortcutIcon(shortcut) ?: appIcon(),
                packageName = pin.packageName,
                shortcutId = pin.shortcutId,
                userSerial = pin.userSerial
            )
        }
    }
}
