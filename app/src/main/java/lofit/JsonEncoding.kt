package lofit

import org.json.JSONStringer

internal inline fun jsonObject(fields: JSONStringer.() -> Unit): String =
    JSONStringer().apply { objectValue(fields) }.toString()

internal inline fun jsonArray(elements: JSONStringer.() -> Unit): String =
    JSONStringer().apply { arrayValue(elements) }.toString()

internal inline fun JSONStringer.objectValue(fields: JSONStringer.() -> Unit) {
    `object`()
    fields()
    endObject()
}

internal inline fun JSONStringer.arrayValue(elements: JSONStringer.() -> Unit) {
    array()
    elements()
    endArray()
}
