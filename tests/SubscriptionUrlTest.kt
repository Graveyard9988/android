package desu.inugram.helpers.proxy

fun main() {
    fun parse(input: String) = requireNotNull(SubscriptionUrl.parse(input))
    for (scheme in listOf("http", "https")) {
        for (host in listOf("192.0.2.1", "[2001:db8::1]", "sub.example.com")) {
            for (path in listOf("/sub/AbC-123", "/api/v1/client/subscribe?token=Ab%2BC+Z==&flag=clash",
                "/s/UUID?key=x&key=y", "/?access_token=ab%2Fcd&sig=01%3D", "/sub.txt")) {
                val url = "$scheme://$host:8443$path"
                val parsed = parse("$url#label")
                check(parsed.endpoint == url)
                check("Authorization" !in parsed.headers("test"))
                check(!SubscriptionUrl.label(url, "12345678").contains(path))
            }
        }
    }
    check(parse("https://EXAMPLE.org/api/ABC").identity == parse("HTTPS://example.org/api/ABC").identity)
    check(parse("https://example.org/?token=X").identity != parse("https://example.org/?token=x").identity)
    val basic = parse("https://user:p%40ss+%25@127.0.0.1:443/sub")
    check(basic.endpoint == "https://127.0.0.1:443/sub")
    check(basic.headers("test")["Authorization"] == "Basic dXNlcjpwQHNzKyU=")
    for (v in listOf("http://", "ftp://test.org", "https://:443", "http://x:65536", "http://x:0", "http://a b")) {
        check(SubscriptionUrl.parse(v) == null)
    }
    println("Subscription URLs, token identity, labels and Basic credentials passed")
}
