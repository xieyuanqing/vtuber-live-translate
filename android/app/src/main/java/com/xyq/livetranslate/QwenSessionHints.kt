package com.xyq.livetranslate

/** 仅读取本场输入里用户明确写出的词对；普通背景文本不推测为术语。 */
object QwenSessionHints {
    fun parse(text: String): Map<String, String> {
        val phrases = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            val separator = line.indexOf('=')
            if (separator < 0 || separator != line.lastIndexOf('=') || line.contains('＝')) continue
            val source = line.substring(0, separator).trim()
            val target = line.substring(separator + 1).trim()
            if (source.isEmpty() || target.isEmpty() || source.length > 80 || target.length > 80) continue
            phrases[source] = target
            if (phrases.size == 12) break
        }
        return phrases.toMap()
    }
}
