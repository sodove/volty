package ru.sodovaya.volty.presentation.settings

/** Every query word must occur in a title, description or subtopic of the same setting. */
internal fun settingsSearchMatches(query: String, fields: List<String>): Boolean {
    fun normalized(text: String) = text.lowercase().replace('ё', 'е')
    val words = normalized(query).split(Regex("\\s+")).filter(String::isNotBlank)
    if (words.isEmpty()) return false
    val searchable = fields.map(::normalized)
    return words.all { word -> searchable.any { word in it } }
}
