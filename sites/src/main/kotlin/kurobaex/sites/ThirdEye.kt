// "Third Eye": finds the full picture on another site when a file is named after its MD5. From KurobaEx's
// ThirdEyeLoader.kt and ThirdEyeSettings.kt. GPLv3. https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import com.google.gson.JsonElement
import com.google.gson.JsonParser

/** A picture site that can be asked for a hash. The keys name fields of its answer, wherever in it they stand. */
data class PictureSource(
    val nameRegex: String = "^([a-f0-9]{32})$",
    /** {key} stands for the hash; without it the hash is added at the end. */
    val address: String = "",
    val fullKey: String = "",
    val previewKey: String = "",
    val sizeKey: String = "",
    val widthKey: String = "",
    val heightKey: String = "",
    val tagsKey: String = "",
    /** Separated by spaces. A picture with one of them is not shown. */
    val bannedTags: String = "",
) {
    val isComplete get() = nameRegex.isNotBlank() && address.startsWith("http") && fullKey.isNotBlank() && previewKey.isNotBlank() &&
        runCatching { Regex(nameRegex) }.isSuccess

    fun hashOf(image: PostImage): String? {
        val hash = runCatching { Regex(nameRegex).find(image.fileName)?.groupValues?.getOrNull(1) }.getOrNull() ?: return null
        // Then the file here is already the original.
        return if (hash.equals(image.md5, ignoreCase = true)) null else hash
    }

    fun addressFor(hash: String) = if ("{key}" in address) address.replace("{key}", hash) else address + hash

    fun readAnswer(json: String, hash: String): PostImage? {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return null
        fun value(key: String) = if (key.isBlank()) null else find(root, key)?.takeIf { it.isJsonPrimitive }?.asString
        val tags = value(tagsKey).orEmpty().lowercase().split(' ', ',').toSet()
        if (bannedTags.lowercase().split(' ').any { it.isNotBlank() && it in tags }) return null
        fun web(text: String?) = text?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val full = web(value(fullKey)) ?: return null
        val extension = full.substringBefore('?').substringAfterLast('.', "").takeIf { it.length in 2..5 } ?: return null
        fun number(key: String) = value(key)?.toDoubleOrNull()?.toLong() ?: 0
        return PostImage(
            "$hash (Third Eye)", extension, web(value(previewKey)) ?: full, full, spoiler = false,
            number(sizeKey), number(widthKey).toInt(), number(heightKey).toInt(),
        )
    }
}

private fun find(element: JsonElement, key: String): JsonElement? = when {
    element.isJsonObject -> element.asJsonObject.get(key) ?: element.asJsonObject.entrySet().firstNotNullOfOrNull { find(it.value, key) }
    element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { find(it, key) }
    else -> null
}
