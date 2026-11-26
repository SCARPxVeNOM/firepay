package com.firepay.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.FirePayApp
import com.firepay.app.core.Crypto
import com.firepay.app.core.Upi
import com.firepay.app.core.rupees
import com.firepay.app.data.Account
import com.firepay.app.data.ClaimDoc
import com.firepay.app.data.Connectivity
import com.firepay.app.data.Profile
import com.firepay.app.data.SettlementDoc
import com.firepay.app.data.Sync
import kotlinx.coroutines.launch

private data class Owed(
    val key: String,
    val name: String,
    val upi: String?,
    val merchantUid: String?,
    val voucherIds: List<String>,
    val amount: Long,
    val claimed: Int,
)

@Composable
fun SettleScreen(me: Profile) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by FirePayApp.store.state.collectAsState()
    val online by Connectivity.online.collectAsState()
    val claims by remember(me.uid) { Sync.watchMyClaims(me.uid) }.collectAsState(emptyList<ClaimDoc>())
    val settlements by remember(me.uid) { Sync.watchSettlements("payerUid", me.uid) }.collectAsState(emptyList<SettlementDoc>())
    var open by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    // A voucher made from a spoken shop name has no UPI ID; learn it from the shop's profile once it claims.
    val shopUpi = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(claims) {
        claims.filter { it.role == "payee" }.mapNotNull { it.merchantUid }.distinct().filterNot(shopUpi::containsKey).forEach { uid ->
            runCatching { Account.publicProfile(uid) }.getOrNull()?.upi?.takeIf { it.isNotBlank() }?.let { shopUpi[uid] = it }
        }
    }

    // When a shop confirms a UPI payment, mark those vouchers settled on this phone.
    LaunchedEffect(settlements, state.ledger) {
        val done = settlements.filter { it.status == "confirmed" }.flatMap { it.voucherIds }.toSet()
        state.ledger.filter { it.id in done && it.status != "settled" }.forEach { FirePayApp.store.putLedger(it.copy(status = "settled")) }
    }

    val owed = remember(state.ledger, claims, settlements, shopUpi.toMap()) {
        val claimByVoucher = claims.filter { it.role == "payee" }.associateBy { it.voucherId }
        val paid = settlements.filter { it.status != "requested" }.flatMap { it.voucherIds }.toSet()
        val groups = linkedMapOf<String, Owed>()
        for (e in state.ledger) {
            if (e.direction != "sent" || e.status == "settled" || e.id in paid) continue
            val claim = claimByVoucher[e.id]
            val upi = e.payload.payee.upi
                ?: claim?.payeeUpi?.takeIf { it.isNotBlank() }
                ?: claim?.merchantUid?.let { shopUpi[it] }
            val key = claim?.merchantUid ?: upi ?: e.payload.payee.name.lowercase()
            val g = groups[key] ?: Owed(key, e.payload.payee.name, upi, claim?.merchantUid ?: e.payload.payee.uid, emptyList(), 0, 0)
            groups[key] = g.copy(
                upi = g.upi ?: upi,
                merchantUid = g.merchantUid ?: claim?.merchantUid,
                voucherIds = g.voucherIds + e.id,
                amount = g.amount + e.payload.amt,
                claimed = g.claimed + if (claim != null) 1 else 0,
            )
        }
        groups.values.sortedByDescending { it.amount }
    }

    fun pay(o: Owed, link: String) {
        // Hand off to the user's own UPI app; FirePay never touches the money.
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        try {
            context.startActivity(Intent.createChooser(intent, "Pay ${rupees(o.amount)} with"))
        } catch (e: ActivityNotFoundException) {
            note = "No UPI app on this phone. Scan the QR below from another phone."
        }
    }

    fun markPaid(o: Owed) {
        scope.launch {
            o.merchantUid?.let {
                Sync.recordSettlement(SettlementDoc(Crypto.randomId(), me.uid, it, o.amount, o.voucherIds, "paid"))
            }
            open = null
        }
    }

    ScreenColumn {
        ScreenTitle("Settle up", "Your offline vouchers, combined into one UPI payment per shop. You pay in your own UPI app.")
        Column {
            Text("You owe", color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily)
            Text(rupees(owed.sumOf { it.amount }), style = FpText.amount(64.sp))
        }

        if (owed.isEmpty()) {
            Text("You're all settled.", fontSize = 18.sp, fontFamily = BodyFamily)
        } else {
            Column {
                HorizontalDivider(color = FP.Rule)
                owed.forEach { o ->
                    val link = o.upi?.let { Upi.link(it, o.name, o.amount, "FirePay ${o.voucherIds.size} vouchers") }
                    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(o.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = BodyFamily)
                                Text(
                                    "${o.voucherIds.size} voucher${if (o.voucherIds.size > 1) "s" else ""}" +
                                        if (o.claimed > 0) ", ${o.claimed} confirmed by the shop" else ", shop hasn't synced yet",
                                    color = FP.Muted,
                                    fontSize = 14.sp,
                                    fontFamily = BodyFamily,
                                )
                            }
                            Text(rupees(o.amount), style = FpText.amount(34.sp))
                        }
                        if (open == o.key) {
                            Panel {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (link != null) {
                                        PrimaryButton("Open UPI app to pay ${rupees(o.amount)}", { pay(o, link) }, Modifier.fillMaxWidth())
                                        QrImage(link, 200.dp, "Pay ${rupees(o.amount)} to ${o.name}")
                                        QuietButton("I've paid", { markPaid(o) }, Modifier.fillMaxWidth())
                                        if (o.merchantUid == null) {
                                            Text("The shop confirms once it syncs its vouchers.", color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily, textAlign = TextAlign.Center)
                                        }
                                        note?.let { Text(it, color = FP.Stamp, fontSize = 14.sp, fontFamily = BodyFamily, textAlign = TextAlign.Center) }
                                    } else {
                                        Text(
                                            "No UPI ID for ${o.name} yet. It appears once the shop syncs, or scan their UPI QR next time you pay.",
                                            textAlign = TextAlign.Center,
                                            fontFamily = BodyFamily,
                                        )
                                    }
                                }
                            }
                        } else {
                            PrimaryButton(
                                if (online) "Pay ${rupees(o.amount)} over UPI" else "Pay when you're online",
                                { open = o.key },
                                Modifier.fillMaxWidth(),
                                enabled = online,
                            )
                        }
                    }
                    HorizontalDivider(color = FP.Rule)
                }
            }
        }
    }
}
