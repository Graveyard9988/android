package desu.inugram.helpers.chat

import java.math.BigDecimal
import java.util.Currency
import java.util.Locale

internal object CurrencyAmounts {
    data class Amount(val start: Int, val end: Int, val original: String, val value: BigDecimal, val code: String)

    private val aliases = mapOf(
        "$" to "USD", "US$" to "USD", "CA$" to "CAD", "C$" to "CAD", "A$" to "AUD", "AU$" to "AUD",
        "HK$" to "HKD", "NZ$" to "NZD", "S$" to "SGD", "R$" to "BRL",
        "€" to "EUR", "£" to "GBP", "¥" to "JPY", "￥" to "JPY", "₽" to "RUB",
        "₴" to "UAH", "₸" to "KZT", "₺" to "TRY", "₹" to "INR", "₩" to "KRW",
        "₪" to "ILS", "฿" to "THB", "₫" to "VND", "₱" to "PHP", "₦" to "NGN",
        "dollar" to "USD", "dollars" to "USD", "euro" to "EUR", "euros" to "EUR",
        "yen" to "JPY", "иен" to "JPY", "иены" to "JPY", "иена" to "JPY", "円" to "JPY",
        "yuan" to "CNY", "юань" to "CNY", "юаня" to "CNY", "юаней" to "CNY", "元" to "CNY",
        "рубль" to "RUB", "рубля" to "RUB", "рублей" to "RUB", "руб." to "RUB",
        "гривна" to "UAH", "гривны" to "UAH", "гривен" to "UAH", "гривня" to "UAH", "гривень" to "UAH", "гривні" to "UAH",
        "доллар" to "USD", "доллара" to "USD", "долларов" to "USD", "доларів" to "USD", "евро" to "EUR", "євро" to "EUR",
        "baht" to "THB", "бат" to "THB", "батов" to "THB", "тенге" to "KZT", "zł" to "PLN", "Kč" to "CZK",
        "won" to "KRW", "dirham" to "AED", "dirhams" to "AED", "rupee" to "INR", "rupees" to "INR",
    ).mapKeys { it.key.lowercase(Locale.ROOT) }

    private val codes = Currency.getAvailableCurrencies().map { it.currencyCode }
        .filterNot { it.startsWith("X") || it in setOf("AMD", "ALL", "TRY", "TOP", "PHP", "MAD") }
        .toSet() + setOf("BTC", "ETH", "TON", "USDT")
    private val suffixCodes = codes + setOf("AMD", "ALL", "TRY", "TOP", "PHP", "MAD")
    private val aliasPattern = aliases.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }
    private const val SPACE = "[\\p{Zs}\\t]"
    private const val NUMBER = "(?:[0-9]{1,3}(?:[ \\u00a0\\u202f.,'’][0-9]{3})+|[0-9]+)(?:[.,][0-9]{1,3})?"
    private const val MULTIPLIER = "[kKmMbBкКмМ]?"
    private val prefix = Regex("(?<![\\p{L}\\p{N}_])((?iu:$aliasPattern)|${codes.joinToString("|")})$SPACE*($NUMBER)($MULTIPLIER)(?![\\p{L}\\p{N}_]|[.,][0-9])")
    private val suffix = Regex("(?<![\\p{L}\\p{N}_])(?<![0-9][.,:/-])($NUMBER)($MULTIPLIER)$SPACE*((?iu:$aliasPattern)|${suffixCodes.joinToString("|")})(?![\\p{L}\\p{N}_])")
    private val groupingSpace = Regex("[ \\u00a0\\u202f'’]")
    private val hasDigit = Regex("[0-9]")

    fun find(text: CharSequence): List<Amount> {
        if (!hasDigit.containsMatchIn(text)) return emptyList()
        val result = ArrayList<Amount>()
        for ((pattern, before) in listOf(prefix to true, suffix to false)) {
            for (match in pattern.findAll(text)) {
                val start = match.range.first
                val end = match.range.last + 1
                if (result.any { it.start < end && start < it.end }) continue
                val token = match.groupValues[if (before) 1 else 3]
                val number = match.groupValues[if (before) 2 else 1]
                val multiplier = match.groupValues[if (before) 3 else 2]
                val value = parseNumber(number, multiplier) ?: continue
                val code = aliases[token.lowercase(Locale.ROOT)] ?: token
                result.add(Amount(start, end, match.value, value, code))
            }
        }
        return result.sortedBy { it.start }
    }

    private fun parseNumber(raw: String, multiplier: String): BigDecimal? {
        val number = raw.replace(groupingSpace, "")
        val separator = maxOf(number.lastIndexOf('.'), number.lastIndexOf(','))
        val fraction = number.length - separator - 1
        val hasMixedSeparators = '.' in number && ',' in number
        val decimal = separator >= 0 && (fraction != 3 || hasMixedSeparators || number.startsWith("0"))
        val digits = number.replace(".", "").replace(",", "")
        if (digits.length > 24) return null
        val exponent = when (multiplier.lowercase(Locale.ROOT)) {
            "k", "к" -> 3
            "m", "м" -> 6
            "b" -> 9
            else -> 0
        }
        return digits.toBigDecimalOrNull()?.scaleByPowerOfTen(exponent - if (decimal) fraction else 0)
    }
}
