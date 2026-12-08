// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.nav

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 顶栏的一个可见项：内置页或用户自定义的应用直达。 */
sealed interface NavEntry {
    val key: String
    val label: String

    data class Builtin(val tab: Tab) : NavEntry {
        override val key: String get() = tab.name
        override val label: String get() = tab.label
    }

    data class Shortcut(
        val id: String,
        override val label: String,
        val packageName: String,
        val enabled: Boolean = true,
    ) : NavEntry {
        override val key: String get() = "shortcut:$id"
    }
}

/** 顶栏布局：顺序、显隐、直达项。持久化在 nav-layout-v1。 */
data class NavLayout(
    val order: List<String> = DEFAULT_ORDER,
    val hidden: Set<String> = emptySet(),
    val shortcuts: List<NavEntry.Shortcut> = emptyList(),
) {
    companion object {
        val BUILTIN_KEYS: List<String> = listOf("HOME", "THEATER", "RANK", "NEW_DRAMA", "LIBRARY", "SETTINGS")
        val DEFAULT_ORDER: List<String> = BUILTIN_KEYS
        /** 首页是启动落地页、设置是返回入口；两者恒定可见，隐藏会让启动页顶栏锚点悬空。 */
        val LOCKED_KEYS: Set<String> = setOf("HOME", "SETTINGS")
        const val MAX_SHORTCUTS: Int = 5

        /**
         * 老用户 prefs 里的顺序可能缺少后来新增的内置页（如「新剧」）。
         * 缺哪个就按 [BUILTIN_KEYS] 的相对位置补进去，不动用户已有顺序；
         * 已含全部内置页时原样返回。
         */
        fun normalizeOrder(saved: List<String>): List<String> {
            val present = saved.toSet()
            val missing = BUILTIN_KEYS.filter { it !in present }
            if (missing.isEmpty()) return saved
            val result = saved.toMutableList()
            for (key in missing) {
                val anchorIndex = BUILTIN_KEYS.indexOf(key) - 1
                var insertAt = result.size
                for (i in anchorIndex downTo 0) {
                    val pos = result.indexOf(BUILTIN_KEYS[i])
                    if (pos >= 0) { insertAt = pos + 1; break }
                }
                result.add(insertAt, key)
            }
            return result
        }
    }

    /** 顶栏实际渲染的项：按 order 排列，剔除隐藏项与停用的直达项。首页与设置永不隐藏。 */
    fun visibleEntries(): List<NavEntry> {
        val byKey = shortcuts.associateBy { it.key }
        return order.mapNotNull { key ->
            if (key in hidden && key !in LOCKED_KEYS) return@mapNotNull null
            when {
                key in LOCKED_KEYS -> Tab.entries.firstOrNull { it.name == key && it.inTopBar }?.let { NavEntry.Builtin(it) }
                key.startsWith("shortcut:") -> byKey[key]?.takeIf { it.enabled }
                else -> Tab.entries.firstOrNull { it.name == key && it.inTopBar }?.let { NavEntry.Builtin(it) }
            }
        }.distinctBy { it.key }
    }

    /** 可排序的全部项（含隐藏项），供「导航次序」面板使用。 */
    fun orderedKeys(): List<String> {
        val known = (BUILTIN_KEYS + shortcuts.map { it.key }).toSet()
        val head = order.filter { it in known }
        return head + (known - head.toSet()).sorted()
    }
}

/** 顶栏布局的本地持久化。 */
class NavLayoutStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nav-layout-v1", Context.MODE_PRIVATE)

    fun load(): NavLayout {
        val raw = prefs.getString("layout", null) ?: return NavLayout()
        return runCatching {
            val o = JSONObject(raw)
            val order = NavLayout.normalizeOrder(strings(o.optJSONArray("order")).ifEmpty { NavLayout.DEFAULT_ORDER })
            val hidden = strings(o.optJSONArray("hidden")).toSet()
            val shortcuts = o.optJSONArray("shortcuts")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val s = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = s.optString("id")
                    val pkg = s.optString("pkg")
                    if (id.isBlank() || pkg.isBlank()) return@mapNotNull null
                    NavEntry.Shortcut(
                        id = id,
                        label = s.optString("label").ifBlank { pkg.substringAfterLast('.') },
                        packageName = pkg,
                        enabled = s.optBoolean("enabled", true),
                    )
                }
            }.orEmpty()
            NavLayout(order = order, hidden = hidden, shortcuts = shortcuts)
        }.getOrDefault(NavLayout())
    }

    fun save(layout: NavLayout) {
        val order = JSONArray().apply { layout.order.forEach { put(it) } }
        val hidden = JSONArray().apply { layout.hidden.forEach { put(it) } }
        val shortcuts = JSONArray().apply {
            layout.shortcuts.forEach { s ->
                put(
                    JSONObject()
                        .put("id", s.id)
                        .put("label", s.label)
                        .put("pkg", s.packageName)
                        .put("enabled", s.enabled)
                )
            }
        }
        val o = JSONObject()
            .put("order", order)
            .put("hidden", hidden)
            .put("shortcuts", shortcuts)
        prefs.edit().putString("layout", o.toString()).apply()
    }

    private fun strings(arr: JSONArray?): List<String> =
        arr?.let { (0 until it.length()).map { i -> it.optString(i) } }.orEmpty()
}
