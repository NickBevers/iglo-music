package com.nickbevers.iglomusic.library.model

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun JSONObject.text(key: String): String = opt(key) as? String ?: invalidField(key)

internal fun JSONObject.nonEmptyText(key: String): String =
    text(key).takeIf { it.isNotEmpty() } ?: invalidField(key)

internal fun JSONObject.optionalText(key: String): String? =
    if (isNull(key)) null else text(key).ifEmpty { null }

internal fun JSONObject.integer(key: String): Int =
    decimal(key).let { number ->
        val integer = number.toInt()
        if (integer.toDouble() == number) integer else invalidField(key)
    }

internal fun JSONObject.optionalInt(key: String): Int? =
    if (isNull(key)) null else integer(key)

internal fun JSONObject.optionalLong(key: String): Long? =
    if (isNull(key)) null else when (val value = opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> invalidField(key)
    }

internal fun JSONObject.decimal(key: String): Double =
    (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: invalidField(key)

internal fun JSONObject.optionalDecimal(key: String): Double? =
    if (isNull(key)) null else decimal(key)

internal fun JSONObject.flag(key: String): Boolean = opt(key) as? Boolean ?: invalidField(key)

internal fun JSONObject.optionalFlag(key: String): Boolean? =
    if (isNull(key)) null else flag(key)

internal fun JSONObject.array(key: String): JSONArray = optJSONArray(key) ?: invalidField(key)

internal fun JSONObject.optionalArray(key: String): JSONArray =
    if (isNull(key)) JSONArray() else array(key)

internal fun JSONObject.strings(key: String): List<String> {
    val items = optionalArray(key)
    return List(items.length()) { index -> items.opt(index) as? String ?: invalidField(key) }
}

internal fun <T> JSONArray.objects(parse: (JSONObject) -> T): List<T> =
    List(length()) { index -> parse(optJSONObject(index) ?: invalidField("array item")) }

private fun invalidField(key: String): Nothing = throw JSONException("Invalid library field: $key")
