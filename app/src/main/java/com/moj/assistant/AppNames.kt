package com.moj.assistant

/**
 * Matches a name said in Persian with a label written in Latin letters
 * ("اسنپ" and "Snapp") by comparing only their consonant sounds.
 */
object AppNames {
    private val persian = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ط' to "t", 'ث' to "s", 'س' to "s", 'ص' to "s",
        'ج' to "g", 'ژ' to "g", 'گ' to "g", 'غ' to "g", 'ق' to "g", 'چ' to "C", 'خ' to "X",
        'د' to "d", 'ذ' to "z", 'ز' to "z", 'ض' to "z", 'ظ' to "z", 'ر' to "r", 'ش' to "S",
        'ف' to "f", 'ک' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n"
    )

    fun sound(text: String): String {
        val latin = text.lowercase()
            .replace("sh", "S").replace("ch", "C").replace("kh", "X")
            .replace("ph", "f").replace("ck", "k").replace("x", "ks")
            .replace(Regex("c(?=[eiy])"), "s").replace('c', 'k').replace('q', 'k').replace('j', 'g')
        val out = StringBuilder()
        for (ch in latin) {
            val next = persian[ch] ?: if (ch in "bdfgklmnprstzSCX") ch.toString() else continue
            if (!out.endsWith(next)) out.append(next)
        }
        return out.toString()
    }
}
