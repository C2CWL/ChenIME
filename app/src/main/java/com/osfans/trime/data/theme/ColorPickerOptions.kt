// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

/** One visible row for explicit pairs that resolve identically in both system modes. */
internal object ColorPickerOptions {
    data class Entry(val primary: String, val ids: List<String>)

    fun entries(schemes: PresetColorSchemes, followSystem: Boolean): List<Entry> {
        if (!followSystem) return schemes.keys.map { Entry(it, listOf(it)) }
        fun links(id: String): Pair<String, String> {
            val scheme = schemes.getValue(id)
            return (scheme["light_scheme"] ?: id) to (scheme["dark_scheme"] ?: id)
        }

        val groups = linkedMapOf<Pair<String, String>, MutableList<String>>()
        for (id in schemes.keys) {
            val pair = links(id)
            val (light, dark) = pair
            val validPair = (id == light || id == dark) && light != dark && light in schemes && dark in schemes &&
                links(light) == pair && links(dark) == pair
            groups.getOrPut(if (validPair) pair else id to id) { mutableListOf() }.add(id)
        }
        return groups.values.map { ids -> Entry(ids.first(), ids) }
    }
}
