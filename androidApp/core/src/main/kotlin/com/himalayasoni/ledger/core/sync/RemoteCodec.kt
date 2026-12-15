package com.himalayasoni.ledger.core.sync

import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.model.Refund
import com.himalayasoni.ledger.core.model.RefundStatus
import java.time.LocalDate

/*
 * Translation between an Entry and the Firestore document the web app reads and writes
 * (users/{uid}/entries/{id}). Field names here are the shared contract; spec/remote-entries.json
 * holds real examples that both apps' tests check against.
 */

/** What a document in the entries collection turned out to be. */
sealed interface RemoteDoc {
    data class EntryDoc(val entry: Entry) : RemoteDoc
    /** A deletion made on another device. */
    data class Tombstone(val id: String, val updatedAt: Long) : RemoteDoc
    /** The web app's private-categories setting (cfg-private). */
    data class Privacy(val privateCategories: Set<String>, val updatedAt: Long) : RemoteDoc
    /** The web app's own categories (cfg-cats): ones you added, and defaults you removed. */
    data class Categories(val custom: List<String>, val removed: List<String>, val updatedAt: Long) : RemoteDoc

    /** Card settings (cfg-cards): each card's statement day. */
    data class Cards(val cards: List<com.himalayasoni.ledger.core.domain.CardSettings>, val updatedAt: Long) : RemoteDoc

    /** Anything else (other settings, future entry types): left alone. */
    data object Other : RemoteDoc
}

fun decodeRemote(id: String, data: Map<String, Any?>): RemoteDoc {
    val updatedAt = data.long("updatedAt")
    if (id == "cfg-private") {
        val cats = (data["privateCats"] as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
        return RemoteDoc.Privacy(cats, updatedAt)
    }
    if (id == "cfg-cats") {
        fun list(k: String) = (data[k] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        return RemoteDoc.Categories(list("custom"), list("removed"), updatedAt)
    }
    if (id == "cfg-cards") {
        val cards = (data["cards"] as? List<*>)?.mapNotNull { c ->
            val m = c as? Map<*, *> ?: return@mapNotNull null
            val name = (m["name"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            fun day(k: String) = (m[k] as? Number)?.toInt()?.takeIf { it in 1..31 }
            com.himalayasoni.ledger.core.domain.CardSettings(name, day("statementDay"), day("dueDay"))
        } ?: emptyList()
        return RemoteDoc.Cards(cards, updatedAt)
    }
    if (data["deleted"] == true) return RemoteDoc.Tombstone(id, updatedAt)
    val type = EntryType.fromKey(data["type"] as? String ?: return RemoteDoc.Other) ?: return RemoteDoc.Other
    val date = (data["date"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return RemoteDoc.Other
    val amount = (data["amount"] as? Number)?.toDouble() ?: return RemoteDoc.Other
    val paidBack = (data["paidBack"] as? Map<*, *>)
        ?.mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? Number)?.toDouble()?.let { key to it } } }
        ?.toMap() ?: emptyMap()
    return RemoteDoc.EntryDoc(
        Entry(
            id = id,
            type = type,
            amount = amount,
            date = date,
            description = data.str("desc"),
            person = data.str("person"),
            category = data.str("cat"),
            mode = data.str("mode").ifBlank { "UPI" },
            note = data.str("note"),
            withPeople = (data["with"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
            includesMe = data["incMe"] as? Boolean ?: true,
            paidBack = paidBack,
            prior = (data["prior"] as? Number)?.toDouble() ?: 0.0,
            card = data.str("card"),
            refund = decodeRefund(data["refund"], date),
            parts = decodeParts(data["parts"]),
            order = decodeOrder(data["order"]),
            createdAt = data.long("createdAt"),
            updatedAt = updatedAt,
        ),
    )
}

/** The document to upload. Deleted entries upload as tombstones, exactly like the web app's. */
fun Entry.encodeRemote(): Map<String, Any?> {
    if (deleted) return mapOf("id" to id, "deleted" to true, "updatedAt" to updatedAt)
    return buildMap {
        put("id", id)
        put("type", type.key)
        put("amount", amount)
        put("desc", description)
        put("person", person)
        put("cat", category)
        put("mode", mode)
        put("date", date.toString())
        put("note", note)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        if (withPeople.isNotEmpty()) { put("with", withPeople); put("incMe", includesMe) }
        if (paidBack.isNotEmpty()) put("paidBack", paidBack)
        if (prior > 0) put("prior", prior)
        if (card.isNotBlank()) put("card", card)
        if (parts.isNotEmpty()) put("parts", parts.map { mapOf("amount" to it.amount, "cat" to it.category) })
        order?.let { put("order", encodeOrder(it)) }
        refund?.let { r ->
            put("refund", buildMap {
                put("amount", r.amount); put("status", r.status.key); put("confirmed", r.confirmed.toString())
                r.received?.let { put("received", it.toString()) }
                if (r.to.isNotBlank()) put("to", r.to)
                if (r.card.isNotBlank()) put("card", r.card)
                if (r.from.isNotBlank()) put("from", r.from)
            })
        }
    }
}

/** An order's items: {app, id, items: [{name, amount, qty, size, mrp, cat, cut}], charges: [{label, amount}]}. Empty fields are left out. */
private fun encodeOrder(o: com.himalayasoni.ledger.core.model.Order): Map<String, Any?> = buildMap {
    if (o.app.isNotBlank()) put("app", o.app)
    if (o.id.isNotBlank()) put("id", o.id)
    put("items", o.items.map { i ->
        buildMap {
            put("name", i.name); put("amount", i.amount)
            if (i.qty != 1) put("qty", i.qty)
            if (i.size.isNotBlank()) put("size", i.size)
            if (i.mrp > 0) put("mrp", i.mrp)
            if (i.category.isNotBlank()) put("cat", i.category)
            if (i.cut) put("cut", true)
        }
    })
    if (o.charges.isNotEmpty()) put("charges", o.charges.map { mapOf("label" to it.label, "amount" to it.amount) })
}

private fun decodeOrder(raw: Any?): com.himalayasoni.ledger.core.model.Order? {
    val m = raw as? Map<*, *> ?: return null
    val items = (m["items"] as? List<*>)?.mapNotNull { x ->
        val i = x as? Map<*, *> ?: return@mapNotNull null
        val name = (i["name"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        com.himalayasoni.ledger.core.model.Item(
            name = name, amount = (i["amount"] as? Number)?.toDouble() ?: return@mapNotNull null,
            qty = (i["qty"] as? Number)?.toInt()?.takeIf { it > 0 } ?: 1, size = i["size"] as? String ?: "",
            mrp = (i["mrp"] as? Number)?.toDouble() ?: 0.0, category = i["cat"] as? String ?: "", cut = i["cut"] == true,
        )
    } ?: emptyList()
    if (items.isEmpty()) return null
    val charges = (m["charges"] as? List<*>)?.mapNotNull { x ->
        val c = x as? Map<*, *> ?: return@mapNotNull null
        com.himalayasoni.ledger.core.model.Charge(c["label"] as? String ?: "", (c["amount"] as? Number)?.toDouble() ?: return@mapNotNull null)
    } ?: emptyList()
    return com.himalayasoni.ledger.core.model.Order(m["app"] as? String ?: "", m["id"] as? String ?: "", items, charges)
}

/** A split's parts: [{amount, cat}]. Anything malformed is skipped; fewer than two parts means no split. */
private fun decodeParts(raw: Any?): List<com.himalayasoni.ledger.core.model.Part> {
    val ps = (raw as? List<*>)?.mapNotNull { p ->
        val m = p as? Map<*, *> ?: return@mapNotNull null
        val amount = (m["amount"] as? Number)?.toDouble()?.takeIf { it > 0 } ?: return@mapNotNull null
        com.himalayasoni.ledger.core.model.Part(amount, m["cat"] as? String ?: "")
    } ?: emptyList()
    return if (ps.size >= 2) ps else emptyList()
}

/** A refund block, if present and sensible. Dates fall back to the entry's date rather than failing. */
private fun decodeRefund(raw: Any?, fallback: LocalDate): Refund? {
    val m = raw as? Map<*, *> ?: return null
    val amount = (m["amount"] as? Number)?.toDouble()?.takeIf { it > 0 } ?: return null
    fun date(k: String) = (m[k] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    return Refund(
        amount = amount,
        status = RefundStatus.fromKey(m["status"] as? String) ?: RefundStatus.AWAITED,
        confirmed = date("confirmed") ?: fallback,
        received = date("received"),
        to = m["to"] as? String ?: "",
        card = m["card"] as? String ?: "",
        from = m["from"] as? String ?: "",
    )
}

/** Conflict rule shared with the web app: the most recent edit wins. */
fun shouldApplyRemote(localUpdatedAt: Long?, remoteUpdatedAt: Long): Boolean =
    localUpdatedAt == null || remoteUpdatedAt > localUpdatedAt

private fun Map<String, Any?>.str(key: String): String = this[key] as? String ?: ""
private fun Map<String, Any?>.long(key: String): Long = (this[key] as? Number)?.toLong() ?: 0L

/** cfg-cards as the web stores it. */
fun encodeCards(cards: List<com.himalayasoni.ledger.core.domain.CardSettings>, updatedAt: Long): Map<String, Any?> = mapOf(
    "id" to "cfg-cards", "updatedAt" to updatedAt,
    "cards" to cards.map { c -> buildMap { put("name", c.name); c.statementDay?.let { put("statementDay", it) }; c.dueDay?.let { put("dueDay", it) } } },
)
