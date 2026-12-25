package za.kilowatch.ultimatefilemanager.tools.model

/**
 * Pure-Kotlin live search and category filter engine for the Tools Hub.
 * Ranks matches by relevance: title prefix > title word prefix > title contains > subtitle/keyword/category match.
 */
object ToolSearchEngine {

    fun filter(
        tools: List<SearchableTool>,
        query: String,
        selectedCategory: ToolCategory? = null
    ): List<SearchableTool> {
        val categoryFiltered = if (selectedCategory != null) {
            tools.filter { it.definition.category == selectedCategory }
        } else {
            tools
        }

        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return categoryFiltered

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }

        return categoryFiltered
            .mapNotNull { item ->
                val score = scoreMatch(item, trimmed, tokens)
                if (score > 0) item to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun scoreMatch(item: SearchableTool, fullQuery: String, tokens: List<String>): Int {
        val title = item.title.lowercase()
        val subtitle = item.subtitle.lowercase()
        val keywords = item.keywords.lowercase()
        val category = item.categoryLabel.lowercase()
        val combined = "$title $subtitle $keywords $category"

        // All query tokens must appear somewhere in the tool metadata
        if (!tokens.all { token -> combined.contains(token) }) {
            return 0
        }

        var score = 10
        if (title == fullQuery) score += 100
        else if (title.startsWith(fullQuery)) score += 60
        else if (title.split(Regex("\\s+")).any { it.startsWith(fullQuery) }) score += 40
        else if (title.contains(fullQuery)) score += 25

        for (token in tokens) {
            if (title.contains(token)) score += 15
            else if (keywords.contains(token)) score += 8
            else if (category.contains(token)) score += 5
        }
        return score
    }
}
