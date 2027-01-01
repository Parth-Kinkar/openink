package io.github.parthkinkar.openink.settings

import org.json.JSONObject

/**
 * One saved set of settings: what Google Drive keeps for each device, and what "Save to a file"
 * writes. Everything unknown or damaged in it is skipped, so sets of older and newer versions work.
 */
data class SettingsSet(
    /** The device it's from, as the user named it. */
    val name: String,
    val savedAt: Long,
    /** The Openink version that saved it. */
    val version: String,
    /** By key name in DataStore; null = not chosen there (the default). Keys the other version doesn't know are missing. */
    val settings: Map<String, Any?>,
    /** The editor's tool choices (see ToolMemory in EditorScreen), without what belongs to one device. */
    val tools: JSONObject?,
    /** The focus timer's settings. */
    val focus: JSONObject?,
) {
    enum class Kind { TEXT, SWITCH, NUMBER }

    fun toJson(): JSONObject = JSONObject()
        .put("openink", TYPE).put("format", 1)
        .put("name", name).put("savedAt", savedAt).put("version", version)
        .apply { content().let { c -> c.keys().forEach { put(it, c.get(it)) } } }

    private fun content() = JSONObject()
        .put("settings", JSONObject().apply { settings.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
        .apply { tools?.let { put("tools", it) }; focus?.let { put("focus", it) } }

    /** Changes when something in the set does, but not just because it's saved again. */
    fun signature(): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest((name + "\n" + content()).toByteArray()).joinToString("") { "%02x".format(it) }

    /** [local] tool choices replaced by this set's; what belongs to one device stays as it is there. */
    fun toolsOver(local: String): String? {
        val set = tools ?: return null
        val here = runCatching { JSONObject(local) }.getOrNull() ?: JSONObject()
        val out = JSONObject(set.toString())
        for (key in DEVICE_TOOLS) { out.remove(key); if (here.has(key)) out.put(key, here.get(key)) }
        return out.toString()
    }

    companion object {
        private const val TYPE = "settings"
        /** Far more than a set ever needs: anything bigger isn't one. */
        const val MAX_BYTES = 1_000_000L
        const val MAX_NAME = 40

        /** The settings that are saved (key name in DataStore). A new setting goes here or in [STAYS]. */
        val SAVED: Map<String, Kind> = linkedMapOf(
            "theme" to Kind.TEXT, "pure_black" to Kind.SWITCH, "keep_screen_on" to Kind.SWITCH,
            "toolbar_position" to Kind.TEXT, "tool_order" to Kind.TEXT, "hidden_tools" to Kind.TEXT,
            "pen_opens_links" to Kind.SWITCH, "tap_opens_links" to Kind.SWITCH,
            "eraser_back_to_pen" to Kind.SWITCH, "eraser_grows" to Kind.SWITCH, "scribble_to_erase" to Kind.SWITCH,
            "pen_pressure" to Kind.SWITCH, "straight_highlighter" to Kind.SWITCH, "hold_to_straighten" to Kind.SWITCH,
            "pen_smoothing" to Kind.NUMBER,
            "double_tap_zoom" to Kind.SWITCH, "finger_taps" to Kind.SWITCH, "two_finger_tap" to Kind.TEXT, "three_finger_tap" to Kind.TEXT,
            "hover_previews" to Kind.SWITCH, "hover_dot" to Kind.SWITCH, "hover_tools" to Kind.SWITCH,
            "hover_notebooks" to Kind.SWITCH, "hover_delay_ms" to Kind.NUMBER,
            "notebook_tabs" to Kind.SWITCH, "fast_scroll" to Kind.SWITCH, "fast_scroll_left" to Kind.SWITCH,
            "night_invert_pictures" to Kind.SWITCH, "night_black_paper" to Kind.SWITCH,
            "library_view" to Kind.TEXT, "library_sort" to Kind.TEXT,
            "library_sidebar_collapsed" to Kind.SWITCH, "library_notebooks_by_folder" to Kind.SWITCH,
            "edit_original_pdfs" to Kind.SWITCH, "skip_silence" to Kind.SWITCH,
            "favourite_templates" to Kind.TEXT, "recent_looks" to Kind.TEXT,
            "new_pages_style" to Kind.TEXT, "new_canvas_style" to Kind.TEXT,
            "palettes" to Kind.TEXT, "recent_colors" to Kind.TEXT,
        )

        /**
         * What never leaves the device with the settings: everything that lets Openink go online or
         * download something (that's agreed to on each device), and what it only remembers for itself.
         */
        val STAYS: Set<String> = setOf(
            "ai_handwriting", "ai_language", "ai_pdf_text", "ai_summary_model", "ai_models_mobile_data",
            "ai_engine", "ai_claude_model", "ai_gemini_model", "ai_cloud_picture", "ai_cloud_consent",
            "drive_recordings", "drive_pdf_template", "drive_pdf_quality",
            "auto_update_check", "found_update", "skipped_update", "last_update_check",
            "support_shown", "new_year_2027_shown", "recent_notebooks", "ignored_links", "toolbar_reset",
            // Saved on its own, as SettingsSet.tools.
            "tool_choices",
        )

        /** Tool choices of one device: whether only the pen writes depends on it having a pen. */
        val DEVICE_TOOLS = listOf("stylusOnly", "penSeen")

        fun cleanName(name: String) = name.filterNot(Char::isISOControl).trim().take(MAX_NAME).trim()

        /** A set of this device: [raw] is everything in DataStore, [tools] the saved tool choices. */
        fun of(name: String, savedAt: Long, version: String, raw: Map<String, Any?>, tools: String, focus: JSONObject?) = SettingsSet(
            name, savedAt, version,
            SAVED.mapValues { (key, kind) -> fitting(kind, raw[key]) },
            runCatching { JSONObject(tools) }.getOrNull()?.apply { DEVICE_TOOLS.forEach(::remove) },
            focus,
        )

        /** Reads a set; null when [text] isn't one. */
        fun read(text: String): SettingsSet? = runCatching {
            val o = JSONObject(text)
            if (o.optString("openink") != TYPE) return null
            val s = o.optJSONObject("settings") ?: return null
            val known = linkedMapOf<String, Any?>()
            for ((key, kind) in SAVED) {
                if (!s.has(key)) continue
                if (s.isNull(key)) known[key] = null else fitting(kind, s.get(key))?.let { known[key] = it }
            }
            // At least one tool always shows.
            val hidden = (known["hidden_tools"] as? String).orEmpty().split(',')
            if (ToolId.entries.all { it.name in hidden }) known["hidden_tools"] = null
            SettingsSet(
                cleanName(o.optString("name")).ifEmpty { "Unnamed device" }, o.optLong("savedAt"), o.optString("version").take(20),
                known, o.optJSONObject("tools"), o.optJSONObject("focus"),
            )
        }.getOrNull()

        private fun fitting(kind: Kind, value: Any?): Any? = when (kind) {
            Kind.TEXT -> value as? String
            Kind.SWITCH -> value as? Boolean
            Kind.NUMBER -> value as? Int
        }
    }
}
