package com.example.m3ucable

data class Channel(
    val number: Int,
    val name: String,
    val category: String,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap()
)

object M3uParser {
    fun parse(m3uContent: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        val lines = m3uContent.lines()

        var currentName = "Channel"
        var currentCategory = "Uncategorized"
        val currentHeaders = mutableMapOf<String, String>()
        var channelNumber = 1

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            when {
                trimmed.startsWith("#EXTINF:") -> {
                    currentName = trimmed.substringAfterLast(",").trim().ifEmpty { "Channel $channelNumber" }
                    val groupMatch = Regex("""group-title="([^"]*)"""").find(trimmed)?.groupValues?.get(1)
                    currentCategory = if (!groupMatch.isNullOrBlank()) groupMatch.trim() else "Uncategorized"
                }
                trimmed.startsWith("#EXTVLCOPT:http-user-agent=") -> {
                    currentHeaders["User-Agent"] = trimmed.substringAfter("=")
                }
                trimmed.startsWith("#EXTVLCOPT:http-referrer=") -> {
                    currentHeaders["Referer"] = trimmed.substringAfter("=")
                }
                !trimmed.startsWith("#") -> {
                    val parts = trimmed.split("|", limit = 2)
                    val cleanUrl = parts[0].trim()
                    if (parts.size > 1) {
                        parts[1].split("&").forEach { param ->
                            val kv = param.split("=", limit = 2)
                            if (kv.size == 2) currentHeaders[kv[0].trim()] = kv[1].trim()
                        }
                    }

                    if (cleanUrl.startsWith("http")) {
                        channels.add(
                            Channel(
                                number = channelNumber++,
                                name = currentName,
                                category = currentCategory,
                                streamUrl = cleanUrl,
                                headers = currentHeaders.toMap()
                            )
                        )
                    }
                    currentHeaders.clear()
                }
            }
        }
        return channels
    }
}
