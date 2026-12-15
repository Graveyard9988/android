package desu.inugram.helpers.proxy

import java.util.Base64

fun main() {
    // entiny: public fixtures from mei-mei/panel_backend/internal/subscription/mtproto_test.go.
    val key = "19f35317df4dff3cab0202fa96ee51de"
    val fake = "ee" + key + "676f6f676c652e636f6d"
    check(MtSecret.type(fake) == "MTProto FakeTLS")
    check(MtSecret.type(fake.uppercase()) == "MTProto FakeTLS")
    check(MtSecret.type(key) == "MTProto")
    check(MtSecret.type("ee" + key.drop(2)) == "MTProto")
    check(MtSecret.type("dd" + key) == "MTProto DD")
    for (v in listOf(key, "dd" + key, fake)) {
        val bytes = v.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val b64 = Base64.getUrlEncoder().encodeToString(bytes)
        check(MtSecret.type(b64) == MtSecret.type(v))
        check(MtSecret.type(b64.trimEnd('=')) == MtSecret.type(v))
    }
    val invalid = listOf(
        "", "00112233", "ee" + key, "ee" + key + "00", "ee" + key + "20",
        "ee" + key + "61ff", "ee" + key + "612e2e62", fake + "0", "dd" + key + "ff", "zz!" + key,
    )
    for (value in invalid) check(MtSecret.type(value) == null)
    println("MTProto classic, DD, EE, Base64URL, malformed key and hostname checks passed")
}
