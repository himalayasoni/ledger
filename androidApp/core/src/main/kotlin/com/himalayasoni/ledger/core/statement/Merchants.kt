package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType

/**
 * Turning a statement's merchant text into a name and a category.
 *
 * Statements print what the card network was told, not what you'd call it: "PYU*ZEPTO MARKETPLACE BANGALORE IN",
 * "JUBILANT FOODWORKS LTD GURGAON IN" (that's Domino's). Three steps, all on the phone:
 * 1. [clean]: drop payment-gateway prefixes (PYU*, RAZ*, PHP*…), company words (PVT LTD, PRIV…), cities and the
 *    country code. "PYU*ZEPTO MARKETPLACE BANGALORE IN" → "Zepto".
 * 2. [KNOWN]: a starter list of common Indian merchants with a name and a category.
 * 3. [MerchantMemory]: what you taught it. Every imported entry keeps the printed text in its comment
 *    ("From statement: …"), so renaming "Jubilant Foodworks" to "Domino's" once, or giving it a category, is
 *    remembered for the next statement. Entries you logged yourself teach it too ("Zepto" → Groceries).
 * What you taught it always beats the starter list.
 */
object Merchants {
    private val gateway = Regex("""^(pyu|raz|php|pay|cca|bd|spay|pp|ccav|paytm|razorpay|payu|cf|ib|upi)\s*[*\-/]\s*""", RegexOption.IGNORE_CASE)
    private val company = Regex(
        """\b(pvt|private|priv|priva|privat|ltd|limited|llp|inc|co|corp|india|internet|marketplace|technologies|tech|services|""" +
            """retail|online|store|stores|food\d*|e-?commerce|solutions|ventures|enterprises|payments?|sub|subscription)\b\.?""",
        RegexOption.IGNORE_CASE,
    )
    private val places = Regex(
        """\b(bangalore|bengaluru|gurgaon|gurugram|mumbai|delhi|new delhi|noida|pune|hyderabad|chennai|kolkata|ahmedabad|""" +
            """jaipur|lucknow|indore|chandigarh|kochi|mohali|thane|navi mumbai|ka|mh|dl|hr|tn|ts|up|in|ind|ca|us|usa|sg|ie|gb)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "PYU*ZEPTO MARKETPLACE BANGALORE IN" → "Zepto"; a known merchant gets its usual name. */
    fun clean(raw: String): String {
        known(raw)?.let { return it.name }
        var t = raw.replace(gateway, "")
        t = t.replace(Regex("""\S+\.(com|in|net|org|io|co)\b""", RegexOption.IGNORE_CASE), " ") // anthropic.com
        t = t.replace(Regex("""\*.*$"""), "").ifBlank { t } // "ANTHROPIC* CLAUDE SUB" → "ANTHROPIC"
        t = t.replace(company, " ").replace(places, " ").replace(Regex("""[0-9]{4,}"""), " ")
        t = t.replace(Regex("""[^\p{L}\p{N}&' .]"""), " ").replace(Regex("""\s+"""), " ").trim().trim('.')
        if (t.isBlank()) t = raw.trim()
        return if (t.any { it.isLowerCase() } && t.any { it.isUpperCase() }) t
        else t.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }
    }

    /**
     * A payment app's name, tidied without guessing: a company suffix run into the name is dropped, words run
     * together are split where the case changes, and words in capitals get a capital only.
     * "AVALIFESTYLEPRODUCTSandSERVICESPRIVATELIMITED" → "Avalifestyleproducts and Services". People's names
     * ("RamSer", "Mukesh Kumar Soni") stay as they are.
     */
    fun upiName(raw: String): String {
        var t = raw.trim()
        // bank narrations: "UPI-RAMSER-ramser@ptys-PYTM0123-500" → "RAMSER"; Paytm statements: "Paid to Netrapal" → "Netrapal"
        val narration = Regex("""^UPI[-/]([^-/@]+)""", RegexOption.IGNORE_CASE).find(t)
        narration?.let { t = it.groupValues[1].trim() }
        t = t.replace(Regex("""^(paid to|money sent to|sent to|received from|money received from|payment to|payment from)\s+""", RegexOption.IGNORE_CASE), "")
        // a bank writes names in capitals: "MUKESH KUMAR SONI" → "Mukesh Kumar Soni" (a short app name like "QD" stays)
        if (t.isNotEmpty() && t.none { it.isLowerCase() } && (t.contains(' ') || narration != null))
            return t.lowercase().split(' ').filter { it.isNotBlank() }.joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }
        if (t.length < 12 || t.contains(' ') || t.count { it.isUpperCase() } < t.length / 2) return t // short ("QD"), spaced or mixed case: as is
        t = t.replace(Regex("""(PRIVATE\s*LIMITED|PRIVATELIMITED|PVT\.?\s*LTD\.?|LIMITED|LTD\.?)$""", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("""(?<=[A-Z]{2})(?=[a-z])|(?<=[a-z])(?=[A-Z])"""), " ")
        return t.split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
            if (w.all { !it.isLowerCase() }) w.lowercase().replaceFirstChar { it.titlecase() } else w
        }
    }

    /** The comparison key for a name: lower case, letters and digits only. "Domino's" → "dominos". */
    fun key(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    data class Known(val name: String, val category: String)

    private val KNOWN: List<Pair<Regex, Known>> = listOf(
        "zepto" to Known("Zepto", "Groceries"),
        "blinkit|grofers" to Known("Blinkit", "Groceries"),
        "swiggy\\s*instamart|instamart" to Known("Instamart", "Groceries"),
        "bigbasket|big basket|bbnow|supermarket grocery" to Known("BigBasket", "Groceries"),
        "dmart|avenue supermarts" to Known("DMart", "Groceries"),
        "jiomart|reliance retail|reliance smart|reliance fresh" to Known("Reliance", "Groceries"),
        "swiggy" to Known("Swiggy", "Food"),
        "zomato" to Known("Zomato", "Food"),
        "jubilant|domino" to Known("Domino's", "Food"),
        "mcdonald|hardcastle|westlife" to Known("McDonald's", "Food"),
        "\\bkfc\\b|devyani" to Known("KFC", "Food"),
        "starbucks|tata starbucks" to Known("Starbucks", "Food"),
        "eatsure|rebel foods|faasos|behrouz" to Known("EatSure", "Food"),
        "amazon\\s*pay|amazonpay" to Known("Amazon Pay", "Shopping"),
        "amazon|amzn" to Known("Amazon", "Shopping"),
        "flipkart" to Known("Flipkart", "Shopping"),
        "myntra" to Known("Myntra", "Shopping"),
        "ajio" to Known("Ajio", "Shopping"),
        "nykaa" to Known("Nykaa", "Shopping"),
        "meesho" to Known("Meesho", "Shopping"),
        "decathlon" to Known("Decathlon", "Shopping"),
        "ikea" to Known("IKEA", "Shopping"),
        "croma" to Known("Croma", "Shopping"),
        "uber" to Known("Uber", "Transport"),
        "\\bola\\b|ani technologies" to Known("Ola", "Transport"),
        "rapido|roppen" to Known("Rapido", "Transport"),
        "\\bhpcl\\b|hindustan petroleum|\\biocl\\b|indian oil|\\bbpcl\\b|bharat petroleum|shell|nayara|fuel|petrol" to Known("Fuel", "Transport"),
        "fastag|nhai" to Known("FASTag", "Transport"),
        "irctc" to Known("IRCTC", "Travel"),
        "makemytrip|make my trip" to Known("MakeMyTrip", "Travel"),
        "goibibo" to Known("Goibibo", "Travel"),
        "cleartrip" to Known("Cleartrip", "Travel"),
        "indigo|interglobe" to Known("IndiGo", "Travel"),
        "air india" to Known("Air India", "Travel"),
        "akasa" to Known("Akasa Air", "Travel"),
        "\\boyo\\b|oravel" to Known("OYO", "Travel"),
        "airbnb" to Known("Airbnb", "Travel"),
        "bookmyshow|bigtree" to Known("BookMyShow", "Fun"),
        "\\bpvr\\b|inox" to Known("PVR INOX", "Fun"),
        "district|paytm insider" to Known("District", "Fun"),
        "netflix" to Known("Netflix", "Bills"),
        "spotify" to Known("Spotify", "Bills"),
        "youtube|google play|google \\*|google storage|google one" to Known("Google", "Bills"),
        "apple\\.com|itunes|apple services" to Known("Apple", "Bills"),
        "anthropic|claude" to Known("Claude", "Bills"),
        "openai|chatgpt" to Known("ChatGPT", "Bills"),
        "hotstar|jiocinema|jiohotstar|disney" to Known("JioHotstar", "Bills"),
        "airtel" to Known("Airtel", "Bills"),
        "reliance jio|\\bjio\\b" to Known("Jio", "Bills"),
        "vodafone|\\bvi\\b" to Known("Vi", "Bills"),
        "bescom|tata power|adani electricity|bses|msedcl|electricity" to Known("Electricity", "Bills"),
        "apollo" to Known("Apollo", "Health"),
        "pharmeasy" to Known("PharmEasy", "Health"),
        "\\b1mg\\b|tata 1mg" to Known("Tata 1mg", "Health"),
        "netmeds" to Known("Netmeds", "Health"),
        "practo" to Known("Practo", "Health"),
        "cult\\.?fit|cure\\.?fit" to Known("Cult", "Health"),
    ).map { (re, k) -> Regex(re, RegexOption.IGNORE_CASE) to k }

    fun known(raw: String): Known? = KNOWN.firstOrNull { it.first.containsMatchIn(raw) }?.second
}

/**
 * What you've called a merchant and filed it under, learned from your entries. [categories] are the ones you've
 * used for it lately, most used first: Swiggy may only ever be Food, but Zepto can be groceries one day and
 * munchies the next.
 */
data class Learned(val name: String, val categories: List<String>) {
    val category: String get() = categories.firstOrNull().orEmpty()
    /** You file this merchant under more than one category: there's no single right guess, so ask. */
    val mixed: Boolean get() = categories.size > 1
}

/** What your past entries teach about merchants: see [Merchants]. */
class MerchantMemory private constructor(
    private val history: Map<String, List<Entry>>,     // the merchant (its cleaned name) → its entries, newest first
) {
    fun lookup(raw: String): Learned? {
        val past = history[Merchants.key(Merchants.clean(raw))] ?: history[Merchants.key(raw)] ?: return null
        val recent = past.take(RECENT)
        // most used first; a tie goes to the more recent
        val cats = recent.groupBy { it.category.lowercase() }
            .map { (_, l) -> Triple(l.first().category, l.size, recent.indexOf(l.first())) }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
        // the name: what you always call it ("Domino's Pizza" for JUBILANT FOODWORKS); when your names for it vary
        // ("Sutta dabbi", "Groceries run" for Zepto), they describe the orders, not the shop, so the shop's own name
        val said = recent.map { it.description.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        val name = if (said.size == 1) said.first() else Merchants.clean(raw)
        return Learned(name, cats)
    }

    companion object {
        /** How many of a merchant's latest entries count: an old habit fades out. */
        private const val RECENT = 10
        const val NOTE_PREFIX = "From statement: "
        /** The comment an imported entry keeps: "From statement: PYU*ZEPTO…" or "From Paytm history: RamSer". */
        fun noteFor(raw: String, upiApp: String?): String =
            (if (upiApp != null) "From $upiApp history: " else NOTE_PREFIX) + raw
        private val fromNote = Regex("""From (?:statement|[\w ]{1,20} history): ([^·\n]+)""")

        fun from(entries: List<Entry>): MerchantMemory {
            val history = HashMap<String, MutableList<Entry>>()
            entries.filter { !it.deleted && it.type == EntryType.SPENT && it.category.isNotBlank() }
                .sortedByDescending { it.updatedAt }
                .forEach { e ->
                    // the printed text of an imported entry is the strongest clue: exactly what the next statement prints
                    val raw = fromNote.find(e.note)?.groupValues?.get(1)?.trim()
                    val source = raw ?: e.description.takeIf { it.isNotBlank() } ?: return@forEach
                    val merchant = Merchants.key(Merchants.clean(source))
                    history.getOrPut(merchant) { mutableListOf() } += e
                    // what you call it now ("Zepto", "Domino's Pizza") points at the same history
                    if (raw != null && e.description.isNotBlank()) {
                        val yours = Merchants.key(Merchants.clean(e.description))
                        if (yours != merchant) history.getOrPut(yours) { mutableListOf() } += e
                    }
                }
            return MerchantMemory(history)
        }
    }
}
