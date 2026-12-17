package com.docreader.app.model

import org.json.JSONArray
import org.json.JSONObject

data class RecentDocument(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val type: DocumentType,
    val sizeBytes: Long,
    val lastOpenedAt: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("uri", uriString)
        put("name", displayName)
        put("mime", mimeType ?: "")
        put("type", type.name)
        put("size", sizeBytes)
        put("ts", lastOpenedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): RecentDocument? {
            val uri = obj.optString("uri", "")
            val name = obj.optString("name", "")
            if (uri.isBlank() || name.isBlank()) return null
            val mime = obj.optString("mime", "").ifBlank { null }
            val typeName = obj.optString("type", "")
            val type = runCatching { DocumentType.valueOf(typeName) }
                .getOrElse { DocumentType.detect(name, mime) }
            return RecentDocument(
                uriString = uri,
                displayName = name,
                mimeType = mime,
                type = type,
                sizeBytes = obj.optLong("size", -1L),
                lastOpenedAt = obj.optLong("ts", 0L)
            )
        }

        fun listToJson(list: List<RecentDocument>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(raw: String?): List<RecentDocument> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        fromJson(arr.getJSONObject(i))?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
