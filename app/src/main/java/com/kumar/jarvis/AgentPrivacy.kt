package com.kumar.jarvis

/** Keep financial/credential windows protected without matching ordinary Settings as ING. */
internal object AgentPrivacy {
    private val protectedAppHints = listOf(
            "bank", "finance", "wallet", "revolut", "wise", "paypal", "payu", "blik",
            "bnp", "bnpparibas", "pkobp", "mbank", "m-bank", "santander",
            "authenticator", "1password", "bitwarden", "keepass", "dashlane", "nordpass",
            "protonpass", "lastpass", "keeper", "authy", "duo", "okta", "microsoftauthenticator",
            "metamask", "trustwallet", "coinbase", "binance", "kraken", "phantom", "exodus",
            "ledger", "rabby", "bybit", "okx", "cashapp", "venmo", "zelle", "stripe",
            "square", "adyen", "klarna", "afterpay", "affirm", "monzo", "n26", "bunq"
        )
    fun isProtectedPackage(raw: String): Boolean {
        val pkg = raw.lowercase(java.util.Locale.ROOT)
        return pkg.isNotBlank() && (protectedAppHints.any { pkg.contains(it) } ||
            pkg.split('.').any { it == "ing" || it.startsWith("mojeing") || it.startsWith("ingbank") })
    }
}
