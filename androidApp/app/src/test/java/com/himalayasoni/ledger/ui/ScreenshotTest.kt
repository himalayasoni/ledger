package com.himalayasoni.ledger.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.himalayasoni.ledger.core.domain.Usual
import com.himalayasoni.ledger.core.domain.recentPeople
import com.himalayasoni.ledger.core.domain.usuals
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.order.withOrder
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.data.sync.SyncStatus
import com.himalayasoni.ledger.ui.account.AccountUiState
import com.himalayasoni.ledger.ui.add.AddEntryActions
import com.himalayasoni.ledger.ui.add.AddEntryContent
import com.himalayasoni.ledger.ui.add.AddEntryState
import com.himalayasoni.ledger.ui.home.HomeTab
import com.himalayasoni.ledger.ui.components.BottomBar
import com.himalayasoni.ledger.ui.components.Tab
import com.himalayasoni.ledger.ui.people.PeopleTab
import com.himalayasoni.ledger.ui.people.PersonPage
import com.himalayasoni.ledger.ui.people.buildPeopleState
import com.himalayasoni.ledger.ui.people.buildPersonState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.himalayasoni.ledger.ui.theme.LocalLedgerColors
import com.himalayasoni.ledger.ui.home.buildHomeState
import com.himalayasoni.ledger.ui.theme.LedgerTheme
import androidx.compose.foundation.background
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Screenshot tests: each screen rendered on the JVM (no phone) to a PNG.
 * `./gradlew :app:recordPaparazziDebug` saves them to src/test/snapshots;
 * `verifyPaparazziDebug` fails if a screen changes by accident.
 */
class ScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6,
        theme = "android:Theme.Material.Light.NoActionBar",
        maxPercentDifference = 0.1,
    )

    private val today = LocalDate.of(2026, 11, 7)

    private fun e(id: String, daysAgo: Long, type: EntryType, amount: Double, desc: String = "", cat: String = "", person: String = "",
                  with: List<String> = emptyList(), mode: String = "UPI", note: String = ""): Entry {
        val date = today.minusDays(daysAgo)
        val at = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli() + id.hashCode() % 1000
        return Entry(id = id, type = type, amount = amount, date = date, description = desc, category = cat, person = person,
            withPeople = with, mode = mode, note = note, createdAt = at, updatedAt = at)
    }

    // roughly the web app's example entries
    private val entries = listOf(
        e("1", 0, EntryType.SPENT, 240.0, "Uber to office", "Transport"),
        e("2", 0, EntryType.SPENT, 20.0, "Chai", "Food", mode = "Cash"),
        e("3", 1, EntryType.SPENT, 1500.0, "Concert tickets", "Fun", with = listOf("Sneha")),
        e("4", 1, EntryType.SPENT, 1450.0, "DMart groceries", "Groceries", mode = "Card", note = "Monthly stock-up"),
        e("5", 2, EntryType.SPENT, 20.0, "Chai", "Food", mode = "Cash"),
        e("6", 3, EntryType.SPENT, 3200.0, "Dinner at Toit", "Food", with = listOf("Rahul", "Amit"), mode = "Card", note = "Birthday treat"),
        e("7", 5, EntryType.SPENT, 2340.0, "Electricity bill", "Bills"),
        e("8", 6, EntryType.RECEIVED, 12000.0, "Freelance payment", "Freelance", note = "Logo project"),
        e("9", 8, EntryType.BORROWED, 300.0, "Auto fare", person = "Priya", mode = "Cash"),
        e("10", 9, EntryType.SPENT, 600.0, "Movie tickets", "Fun", with = listOf("Priya")),
        e("11", 10, EntryType.GOT_BACK, 500.0, person = "Rahul", note = "Part of last month"),
        e("12", 14, EntryType.SPENT, 20.0, "Chai", "Food", mode = "Cash"),
        e("13", 15, EntryType.SPENT, 649.0, "Netflix", "Fun", mode = "Card"),
        e("14", 24, EntryType.SPENT, 18000.0, "Rent", "Rent"),
        e("15", 33, EntryType.SPENT, 2100.0, "DMart groceries", "Groceries", mode = "Card"),
        e("16", 41, EntryType.LENT, 2000.0, person = "Rahul", mode = "Cash"),
        e("18", 2, EntryType.SPENT, 1500.0, "Train to Jaipur", "Travel").copy(
            refund = com.himalayasoni.ledger.core.model.Refund(1320.0, com.himalayasoni.ledger.core.model.RefundStatus.AWAITED, today.minusDays(1))),
        e("19", 1, EntryType.SPENT, 2499.0, "Running shoes", "Shopping", mode = "Card").copy(card = "HDFC"),
        e("20", 0, EntryType.CARD_BILL, 2000.0, mode = "UPI").copy(card = "HDFC"),
    ).sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })

    private val account = AccountUiState(configured = true, email = "you@gmail.com", status = SyncStatus.Synced(0))

    private object NoActions : AddEntryActions {
        override fun onType(t: EntryType) {}
        override fun onKey(key: String) {}
        override fun onDescription(v: String) {}
        override fun pickUsual(u: Usual) {}
        override fun onPerson(v: String) {}
        override fun addPerson(name: String) {}
        override fun removePerson(name: String) {}
        override fun onIncludesMe(v: Boolean) {}
        override fun onCategory(c: String) {}
        override fun onMode(m: String) {}
        override fun onDate(d: LocalDate) {}
        override fun onNote(v: String) {}
        override fun setKeypad(on: Boolean) {}
        override fun save() {}
        override fun delete() {}
        override fun applySaid(text: String) {}
        override fun addCategory(name: String) {}
        override fun onCard(name: String) {}
        override fun useAmount(amount: Double) {}
        override fun linkTo(id: String?) {}
    }

    /** A tab inside the app frame (background + bottom bar), like AppShell draws it. */
    private fun framed(dark: Boolean, tab: Tab, content: @androidx.compose.runtime.Composable () -> Unit) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.bg)) {
                content()
                BottomBar(tab, {}, {}, Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    private fun home(dark: Boolean) = framed(dark, Tab.HOME) {
        HomeTab(buildHomeState(entries, today, ZoneOffset.UTC), account, {}, {}, {}, {}, {})
    }

    @Test fun people() = framed(false, Tab.PEOPLE) {
        PeopleTab(buildPeopleState(entries + kanika, entries + kanika, today), {}, {}, {}, {})
    }

    @Test fun person() = framed(false, Tab.PEOPLE) {
        PersonPage(buildPersonState("Rahul", entries, entries, today), {}, {}, {}, {}, {})
    }

    @Test fun search() = framed(false, Tab.SEARCH) {
        com.himalayasoni.ledger.ui.search.SearchTab(
            com.himalayasoni.ledger.ui.search.buildSearchState(entries, com.himalayasoni.ledger.core.domain.Filters(), today), {}, {}, {}, {},
        )
    }

    @Test fun search_filtered() = framed(false, Tab.SEARCH) {
        val f = com.himalayasoni.ledger.core.domain.Filters(query = "dinner", person = "Rahul", sort = com.himalayasoni.ledger.core.domain.SortBy.BIGGEST)
        com.himalayasoni.ledger.ui.search.SearchTab(com.himalayasoni.ledger.ui.search.buildSearchState(entries, f, today), {}, {}, {}, {})
    }

    private object NoInsights : com.himalayasoni.ledger.ui.insights.InsightsActions {
        override fun yearView(on: Boolean) {}
        override fun step(by: Int) {}
        override fun openMonth(m: java.time.YearMonth) {}
        override fun pickDay(d: LocalDate) {}
        override fun toggleCategory(c: String) {}
        override fun trendCategory(c: String) {}
        override fun trendYears(on: Boolean) {}
        override fun trendBar(i: Int) {}
    }

    /** Insights is long, so it's captured as several screens, each scrolled to a different card. */
    private fun insights(sel: com.himalayasoni.ledger.ui.insights.InsightsSelection, vararg firstItems: Int) {
        for (first in firstItems) paparazzi.snapshot("from$first") {
            LedgerTheme(dark = false) {
                Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.bg)) {
                    com.himalayasoni.ledger.ui.insights.InsightsTab(
                        com.himalayasoni.ledger.ui.insights.buildInsights(entries, sel, today), NoInsights, {}, {}, {}, {},
                        listState = androidx.compose.foundation.lazy.rememberLazyListState(first),
                    )
                }
            }
        }
    }

    @Test fun insights_month() = insights(com.himalayasoni.ledger.ui.insights.InsightsSelection(
        month = java.time.YearMonth.of(2026, 11), openCategory = "Food"), 0, 4, 5, 6, 7, 9)

    @Test fun insights_year() = insights(com.himalayasoni.ledger.ui.insights.InsightsSelection(
        yearView = true, year = 2026, month = java.time.YearMonth.of(2026, 11), trendYears = true), 0, 5)

    // a repayment with no loan in Ledger, to show the "Check this balance" card
    private val kanika = e("17", 4, EntryType.PAID_BACK, 700.0, person = "Kanika")

    private fun sheet(dark: Boolean, s: AddEntryState, typing: Boolean = false) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.background(if (dark) androidx.compose.ui.graphics.Color(0xFF151F1C) else androidx.compose.ui.graphics.Color.White),
            ) { AddEntryContent(s, NoActions, typing = typing, onFocus = {}, onClose = {}, onShowKeypad = {}, onSave = {}) }
        }
    }

    private val fresh = AddEntryState(date = today, allUsuals = entries.usuals(), recentPeople = entries.recentPeople())

    @Test fun home_light() = home(false)
    @Test fun home_dark() = home(true)
    @Test fun add_light() = sheet(false, fresh)
    @Test fun add_dark() = sheet(true, fresh)
    @Test fun add_typed() = sheet(false, fresh.copy(amountText = "1200", description = "Dinner", withPeople = listOf("Rahul", "Amit"), category = "Food"))
    @Test fun add_heard() = sheet(false, fresh.copy(type = EntryType.LENT, typeTouched = true, amountText = "200", person = "Ashish",
        heard = "lent 200 to ashish", heardNote = "Check it and tap Save.", keypadOn = false))
    @Test fun add_cardbill() = sheet(false, fresh.copy(
        type = EntryType.CARD_BILL, typeTouched = true, amountText = "12000", card = "HDFC", cards = listOf("HDFC", "SBI"), keypadOn = false,
    ))
    @Test fun add_split() = sheet(false, fresh.copy(
        amountText = "500", description = "Blinkit", keypadOn = false, activePart = 1,
        categories = listOf("Food", "Groceries", "Cigarettes", "Munchies", "Transport", "Other"),
        splits = listOf(com.himalayasoni.ledger.ui.add.SplitPart("350", "Cigarettes"), com.himalayasoni.ledger.ui.add.SplitPart("", "Munchies")),
    ))
    @Test fun entry_split() = entryPage(blinkit)
    @Test fun rows_split() = paparazzi.snapshot {
        LedgerTheme(dark = false) {
            Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.bg).padding(16.dp)) {
                com.himalayasoni.ledger.ui.home.dayGroups(listOf(blinkit), today).forEach { com.himalayasoni.ledger.ui.components.DaySection(it) {} }
            }
        }
    }
    private val blinkit = Entry(
        id = "b1", type = EntryType.SPENT, amount = 500.0, date = today, description = "Blinkit", category = "Cigarettes", mode = "UPI",
        parts = listOf(com.himalayasoni.ledger.core.model.Part(350.0, "Cigarettes"), com.himalayasoni.ledger.core.model.Part(150.0, "Munchies")),
        createdAt = 1, updatedAt = 1,
    )
    // statement review: a few rows of the real SBI statement, with one Zepto you'd logged yourself
    private fun statementState(upi: Boolean, open: Int? = null): com.himalayasoni.ledger.ui.statement.StatementUiState {
        val d = { m: Int, day: Int -> java.time.LocalDate.of(2026, m, day) }
        val scan = if (!upi) com.himalayasoni.ledger.core.statement.StatementScan(listOf(
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 7), "CARD CASHBACK CREDIT", 1279.0, true),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 16), "PAYMENT RECEIVED 000000000EKT59UI1ZO204N", 27435.0, true),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 7), "ZEPTO MARKETPLACE PRIV BANGALORE IN", 363.0, false),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 9), "SWIGGY PVT LTD FOOD1 BENGALURU IN", 253.0, false),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 13), "thumpN aharashtraind IN", 17237.16, false, emi = true),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 15), "PHP*Zepto Bengaluru IN", 428.0, false),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 15), "PHP*Zepto Bengaluru IN", 428.0, true),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 28), "JUBILANT FOODWORKS LTD GURGAON IN", 690.9, false),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 29), "ZEPTO MARKETPLACE PRIV Bangalore IN", 809.0, false),
            com.himalayasoni.ledger.core.statement.StatementRow(d(10, 31), "Zepto Bengaluru IN", 428.0, false),
        ), d(10, 8), d(11, 7)) else com.himalayasoni.ledger.core.statement.StatementScan(listOf(
            com.himalayasoni.ledger.core.statement.StatementRow(d(12, 5), "RamSer", 500.0, false, time = "06:36 PM", tag = "Fuel"),
            com.himalayasoni.ledger.core.statement.StatementRow(d(12, 5), "Suraj", 60.0, false, time = "03:13 PM", tag = "Money Transfer"),
            com.himalayasoni.ledger.core.statement.StatementRow(d(12, 4), "Netrapal", 25.0, false, time = "06:32 PM", tag = "Food"),
            com.himalayasoni.ledger.core.statement.StatementRow(d(12, 4), "Netrapal", 25.0, false, time = "04:26 PM", tag = "Food"),
            com.himalayasoni.ledger.core.statement.StatementRow(d(12, 3), "Pacific Jasola", 30.0, false, time = "08:27 PM", tag = "Food"),
        ), source = com.himalayasoni.ledger.core.statement.ScanSource.UPI, app = "Paytm")
        val mine = listOf(Entry(id = "z", type = EntryType.SPENT, amount = if (upi) 25.0 else 363.0, date = if (upi) d(12, 4) else d(10, 8),
            description = if (upi) "Chai" else "Zepto", category = "Munchies", mode = if (upi) "UPI" else "Card", createdAt = 1, updatedAt = 1))
        val cats = listOf("Food", "Groceries", "Munchies", "Shopping", "Transport", "Bills", "Other")
        return com.himalayasoni.ledger.ui.statement.StatementUiState(
            title = if (upi) "Paytm history" else "Card statement", period = if (upi) "3 Dec – 5 Dec" else "8 Oct – 7 Nov 2026",
            upi = upi, card = if (upi) "" else "SBI", cards = listOf("SBI", "HDFC"), categories = cats,
            rows = com.himalayasoni.ledger.core.statement.planImport(scan, mine, "SBI", cats).map {
                when {
                    it.index == open -> it.copy(comment = "Pizza night", withPeople = listOf("Rahul", "Shubham Chaturvedi"))
                    it.key == "zepto" && it.category.isBlank() -> it.copy(suggestions = listOf("Groceries", "Munchies"))
                    else -> it
                }
            }, open = open, people = listOf("Rahul", "Dad", "Siddhant"),
        )
    }
    @Test fun statement_review() = paparazzi.snapshot {
        LedgerTheme(dark = false) { com.himalayasoni.ledger.ui.statement.StatementPage(statementState(false), object : com.himalayasoni.ledger.ui.statement.StatementActions {}, {}) }
    }
    @Test fun statement_review_open() = paparazzi.snapshot {
        LedgerTheme(dark = true) { com.himalayasoni.ledger.ui.statement.StatementPage(statementState(false, open = 7), object : com.himalayasoni.ledger.ui.statement.StatementActions {}, {}) }
    }
    // a Zepto order renamed "Sutta dabbi": the link to copy it to the other Zepto order wraps onto two lines
    @Test fun statement_review_shop() = paparazzi.snapshot {
        val st = statementState(false, open = 8)
        LedgerTheme(dark = true) {
            com.himalayasoni.ledger.ui.statement.StatementPage(
                st.copy(rows = st.rows.map { if (it.index == 8) it.copy(name = "Sutta dabbi", category = "Munchies") else it }),
                object : com.himalayasoni.ledger.ui.statement.StatementActions {}, {},
            )
        }
    }
    @Test fun paytm_review() = paparazzi.snapshot {
        LedgerTheme(dark = false) { com.himalayasoni.ledger.ui.statement.StatementPage(statementState(true), object : com.himalayasoni.ledger.ui.statement.StatementActions {}, {}) }
    }
    @Test fun locked_pdf() = paparazzi.snapshot {
        LedgerTheme(dark = false) {
            com.himalayasoni.ledger.ui.statement.LockedPdfPage(com.himalayasoni.ledger.ui.statement.PendingImport.Locked(java.io.File("x.pdf"), wrong = true), { _, _ -> }, {})
        }
    }
    @Test fun card_page() = framed(false, Tab.HOME) {
        com.himalayasoni.ledger.ui.cards.CardPage(com.himalayasoni.ledger.ui.cards.buildCardState(entries, "HDFC", 5, today, 3), onBack = {}, onStatementDay = {}, onOpen = {}, onPayBill = {})
    }
    @Test fun add_typing() = sheet(false, fresh.copy(amountText = "240", description = "Uber", keypadOn = false), typing = true)
    @Test fun add_received_linked() = sheet(false, fresh.copy(
        type = EntryType.RECEIVED, typeTouched = true, amountText = "1500", person = "Dad", keypadOn = false,
        linkable = listOf(com.himalayasoni.ledger.ui.add.LinkOption("6", "Dinner at Toit", "₹3,200 · 4 Nov")), linkTo = "6",
    ))
    @Test fun add_edit_spend() = sheet(false, fresh.copy(
        editing = entries.first { it.id == "18" }, type = EntryType.SPENT, typeTouched = true, amountText = "1500",
        description = "Train to Jaipur", category = "Travel", keypadOn = false,
    ))
    @Test fun add_lent() = sheet(false, fresh.copy(type = EntryType.LENT, typeTouched = true, amountText = "500", person = "", keypadOn = false))

    /** The quick add pop-up as it sits over the home screen: a stand-in wallpaper, the dim, then the sheet (88% tall). */
    private fun popup(dark: Boolean, s: AddEntryState) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            val c = LocalLedgerColors.current
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(androidx.compose.ui.graphics.Color(0xFF3D6E8F), androidx.compose.ui.graphics.Color(0xFF9C7A5B))))) {
                Box(Modifier.fillMaxSize().background(c.scrim))
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.88f)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(c.surface),
                ) {
                    AddEntryContent(s, NoActions, typing = false, onFocus = {}, onClose = {}, onShowKeypad = {}, onSave = {},
                        modifier = Modifier.padding(top = 20.dp))
                }
            }
        }
    }

    @Test fun quickadd_light() = popup(false, fresh)
    @Test fun quickadd_dark() = popup(true, fresh)
    @Test fun quickadd_cardbill() = popup(false, fresh.copy(type = EntryType.CARD_BILL, typeTouched = true, cards = listOf("HDFC", "SBI")))

    /* ---------- entry page, row actions, money back card, mini quick add ---------- */

    private val treat = e("21", 1, EntryType.SPENT, 1500.0, "Birthday treat", "Food", note = "Dad said he'd cover it").copy(
        refund = com.himalayasoni.ledger.core.model.Refund(1500.0, com.himalayasoni.ledger.core.model.RefundStatus.RECEIVED,
            today.minusDays(1), today, to = "UPI", from = "Dad"))
    private val dinner = entries.first { it.id == "6" }.copy(paidBack = mapOf("rahul" to 1066.67, "amit" to 500.0))
    private val train = entries.first { it.id == "18" }

    private fun entryPage(e: Entry, dark: Boolean = false) = framed(dark, Tab.HOME) {
        com.himalayasoni.ledger.ui.entry.EntryPage(
            com.himalayasoni.ledger.ui.entry.buildEntryDetail(e, entries + e, today), onBack = {}, onAction = {}, onCard = {}, backLabel = "Home",
        )
    }

    // orders: a Blinkit order read off two screenshots, going on the payment Paytm's history already logged
    private val blinkitRead = com.himalayasoni.ledger.core.order.ReadOrder(
        app = "Blinkit", id = "ORD48344065047",
        items = listOf(
            com.himalayasoni.ledger.core.model.Item("Uncle Chipps Spicy Treat Potato Chips", 20.0, size = "53 g"),
            com.himalayasoni.ledger.core.model.Item("Lay's India's Magic Masala Potato Chips", 32.0, size = "75 g", mrp = 35.0),
            com.himalayasoni.ledger.core.model.Item("Classic Connect", 428.0, size = "20 pcs"),
            com.himalayasoni.ledger.core.model.Item("Organic Mud Hookah Chillum by Smokey Lust", 75.0, size = "1 pc"),
            com.himalayasoni.ledger.core.model.Item("Pre-Cut Hookah Foil by Cocoyaya", 100.0, size = "25 pcs"),
        ),
        itemTotal = 655.0,
        charges = listOf(com.himalayasoni.ledger.core.model.Charge("Convenience charge", 18.0), com.himalayasoni.ledger.core.model.Charge("Delivery charges", 12.0)),
        paid = 685.0,
    )
    private val blinkitPaid = Entry("bk", EntryType.SPENT, 685.0, today.minusDays(1), description = "Blinkit", category = "Munchies", mode = "UPI", createdAt = 1, updatedAt = 1)
    private val orderCats = listOf("Food", "Groceries", "Munchies", "Cigarettes", "Transport", "Shopping")
    @Test fun order_review() = paparazzi.snapshot {
        LedgerTheme(dark = false) {
            com.himalayasoni.ledger.ui.order.OrderPage(
                com.himalayasoni.ledger.ui.order.buildOrderState(
                    blinkitRead, entries + blinkitPaid, orderCats, emptySet(), today, null,
                    com.himalayasoni.ledger.ui.order.OrderEditsView(items = mapOf(2 to "Cigarettes", 3 to "Cigarettes", 4 to "Cigarettes")), false,
                ),
                object : com.himalayasoni.ledger.ui.order.OrderActions {}, {},
            )
        }
    }
    // an Instamart order whose first price may be misread, no payment logged yet, an item open to pick its category
    @Test fun order_review_check() = paparazzi.snapshot {
        val read = com.himalayasoni.ledger.core.order.ReadOrder(
            app = "Swiggy Instamart", id = "240305478648651",
            items = listOf(
                com.himalayasoni.ledger.core.model.Item("Swastik Housewares Glass Ash Tray (11x11c", 789.0, cut = true),
                com.himalayasoni.ledger.core.model.Item("Gatorade Blue Bolt Zero Sugar", 20.0),
            ),
            itemTotal = 109.0, paid = 116.0, unsure = setOf(0),
            charges = listOf(com.himalayasoni.ledger.core.model.Charge("Delivery Fee", 30.0), com.himalayasoni.ledger.core.model.Charge("Handling Fee", 7.0), com.himalayasoni.ledger.core.model.Charge("Offer Discount", -30.0)),
        )
        LedgerTheme(dark = true) {
            com.himalayasoni.ledger.ui.order.OrderPage(
                com.himalayasoni.ledger.ui.order.buildOrderState(read, entries, orderCats, emptySet(), today, "1 of 2",
                    com.himalayasoni.ledger.ui.order.OrderEditsView(category = "Cigarettes", items = mapOf(1 to "Food"), open = 1), false),
                object : com.himalayasoni.ledger.ui.order.OrderActions {}, {},
            )
        }
    }
    private val blinkitWithItems = blinkitPaid.copy(category = "Cigarettes").withOrder(blinkitRead.toOrder().copy(items = blinkitRead.items.mapIndexed { i, it -> it.copy(category = if (i < 2) "Munchies" else "Cigarettes") }), 2)
    @Test fun entry_items() = framed(false, Tab.HOME) {
        com.himalayasoni.ledger.ui.entry.EntryPage(
            com.himalayasoni.ledger.ui.entry.buildEntryDetail(blinkitWithItems, entries + blinkitWithItems, today, orderCats), onBack = {}, onAction = {}, onCard = {}, backLabel = "Home",
        )
    }
    @Test fun search_items() = framed(false, Tab.SEARCH) {
        com.himalayasoni.ledger.ui.search.SearchTab(
            com.himalayasoni.ledger.ui.search.buildSearchState(entries + blinkitWithItems, com.himalayasoni.ledger.core.domain.Filters(query = "hookah"), today), {}, {}, {}, {},
        )
    }

    @Test fun entry_moneyback_person() = entryPage(treat)
    @Test fun entry_shared() = entryPage(dinner)
    @Test fun entry_refund_awaited() = entryPage(train)
    @Test fun entry_refund_awaited_dark() = entryPage(train, dark = true)
    @Test fun entry_card_spend() = entryPage(entries.first { it.id == "19" })
    @Test fun entry_lent() = entryPage(entries.first { it.id == "16" })

    /** A day's rows with an awaited refund: the "Mark arrived" chip sits under its amount. */
    private fun rows(dark: Boolean) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.bg).padding(16.dp)) {
                androidx.compose.foundation.layout.Column {
                    com.himalayasoni.ledger.ui.home.dayGroups(listOf(train, entries.first { it.id == "5" }, treat.copy(date = today.minusDays(2))), today)
                        .forEach { com.himalayasoni.ledger.ui.components.DaySection(it) {} }
                }
            }
        }
    }
    @Test fun rows_mark_arrived() = rows(false)
    @Test fun rows_mark_arrived_dark() = rows(true)

    private fun moneyBackCard(dark: Boolean, f: com.himalayasoni.ledger.ui.entry.MoneyBackForm) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            val c = LocalLedgerColors.current
            Box(Modifier.fillMaxSize().background(c.scrim)) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(c.surface)
                        .padding(top = 20.dp),
                ) { com.himalayasoni.ledger.ui.entry.MoneyBackContent(f, {}, {}, {}, {}) }
            }
        }
    }
    private val names = listOf("Dad", "Sneha", "Rahul", "Priya")
    @Test fun moneyback_new() = moneyBackCard(false, com.himalayasoni.ledger.ui.entry.moneyBackForm(train, names, listOf("HDFC"), LocalDate.now()))
    @Test fun moneyback_part_dark() = moneyBackCard(true,
        com.himalayasoni.ledger.ui.entry.moneyBackForm(train, names, listOf("HDFC"), LocalDate.now()).typePart("1320"))
    @Test fun moneyback_person_card() = moneyBackCard(false,
        com.himalayasoni.ledger.ui.entry.moneyBackForm(entries.first { it.id == "19" }, names, listOf("HDFC", "SBI"), LocalDate.now())
            .pickFrom("Sneha").pickTo("Card"))
    @Test fun moneyback_shared() = moneyBackCard(false,
        com.himalayasoni.ledger.ui.entry.moneyBackForm(dinner.copy(refund = treat.refund), names, emptyList(), LocalDate.now()))

    /** The mini quick add over the home screen: sized to its content, at the bottom. */
    private fun mini(dark: Boolean, s: AddEntryState, typing: Boolean = false) = paparazzi.snapshot {
        LedgerTheme(dark = dark) {
            val c = LocalLedgerColors.current
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(androidx.compose.ui.graphics.Color(0xFF3D6E8F), androidx.compose.ui.graphics.Color(0xFF9C7A5B))))) {
                Box(Modifier.fillMaxSize().background(c.scrim))
                androidx.compose.foundation.layout.Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(c.surface),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(40.dp, 4.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(c.line))
                    com.himalayasoni.ledger.ui.add.MiniAddContent(s, NoActions, typing = typing, onFocus = {}, onShowKeypad = {}, onSave = {}, onMic = {}, onOpenApp = {})
                }
            }
        }
    }
    private val miniFresh = fresh.copy(mini = true, mode = "UPI")
    @Test fun mini_light() = mini(false, miniFresh)
    @Test fun mini_dark() = mini(true, miniFresh)
    @Test fun mini_typed() = mini(false, miniFresh.copy(amountText = "240", description = "Uber"))
    @Test fun mini_scanned() = mini(false, miniFresh.copy(
        amountText = "1249", description = "Swiggy", note = "UPI ref 432811112222", keypadOn = false, heard = "",
        heardFrom = "Paytm screenshot", heardNote = "Check it, pick a category and tap Save.",
    ))
    @Test fun mini_scan_dupe() = mini(false, miniFresh.copy(
        amountText = "40", description = "Sharma Tea Stall", keypadOn = false, heard = "",
        heardFrom = "PhonePe screenshot", heardNote = "Already logged: Chai on 24 Nov",
    ))
    @Test fun mini_typing_dark() = mini(true, miniFresh.copy(amountText = "180", description = "Medicines", keypadOn = false), typing = true)

    @Test fun reminders_settings() = paparazzi.snapshot {
        LedgerTheme(dark = false) {
            Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.surface).padding(16.dp)) {
                com.himalayasoni.ledger.ui.account.RemindersContent(
                    com.himalayasoni.ledger.data.prefs.ReminderSettings(daily = true, weeklyPeople = true),
                    notificationsAllowed = false, onChange = {}, onAllow = {},
                )
            }
        }
    }

    @Test fun side_button_settings() = paparazzi.snapshot {
        LedgerTheme(dark = false) {
            Box(Modifier.fillMaxSize().background(LocalLedgerColors.current.surface).padding(16.dp)) {
                com.himalayasoni.ledger.ui.account.SideButtonContent(
                    com.himalayasoni.ledger.LaunchPrefs.Mode.SIDE, "android" to false, onMode = {},
                )
            }
        }
    }
}
