package com.ferrotune.feature.library.data

import com.ferrotune.core.network.SORT_DESC
import com.ferrotune.core.network.defaultSortDirection

enum class SortDir(val apiValue: String) {
    ASC("asc"),
    DESC("desc");

    companion object {
        fun fromApiValue(value: String?): SortDir? = entries.firstOrNull { it.apiValue == value }

        /** Direction [field] starts in when picked (`defaultSortDirection()`). */
        fun defaultFor(field: String): SortDir = if (defaultSortDirection(field) == SORT_DESC) DESC else ASC
    }
}
