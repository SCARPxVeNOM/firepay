package com.firepay.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.FirePayApp
import com.firepay.app.core.Decoded
import com.firepay.app.core.RiskRules
import com.firepay.app.core.SignedVoucher
import com.firepay.app.core.Upi
import com.firepay.app.core.Vouchers
import com.firepay.app.core.rupees
import com.firepay.app.data.Config
import com.firepay.app.data.LedgerEntry
import com.firepay.app.data.Profile
import kotlinx.coroutines.launch

private data class VoucherCheck(val ok: Boolean, val text: String, val blocking: Boolean = false)

private data class Scan(val voucher: SignedVoucher? = null, val error: String? = null, val checks: List<VoucherCheck> = emptyList(), val ms: Long)

/** Everything here runs on the phone: signature, payee, limits, replay. No network needed. */
private fun inspect(code: String, me: Profile): Scan {
    val t0 = SystemClock.elapsedRealtime()
    val d = Vouchers.decode(code)
    val ms = { maxOf(1, SystemClock.elapsedRealtime() - t0) }
    if (d is Decoded.Bad) return Scan(error = d.reason, ms = ms())
    val v = (d as Decoded.Ok).voucher
    val p = v.payload
    val checks = mutableListOf(VoucherCheck(true, "Signature valid, nothing was changed after signing"))

    val payeeUpi = p.payee.upi
    val forMe = if (payeeUpi != null) payeeUpi.equals(me.upi, ignoreCase = true)
    else RiskRules.norm(p.payee.name) == RiskRules.norm(me.name) ||
        RiskRules.similarity(RiskRules.norm(p.payee.name), RiskRules.norm(me.name)) > 0.75
    checks += if (forMe) VoucherCheck(true, "Made out to you${payeeUpi?.let { " ($it)" } ?: ""}")
    else VoucherCheck(false, "Made out to \"${p.payee.name}${payeeUpi?.let { ", $it" } ?: ""}\", not your shop", blocking = payeeUpi != null)

    val max = Config.long("offline_voucher_max_inr") * 100
    checks += if (p.amt <= max) VoucherCheck(true, "Within the ₹${max / 100} offline limit")
    else VoucherCheck(false, "Over the ₹${max / 100} offline limit", blocking = true)

    val existing = FirePayApp.store.state.value.ledger.firstOrNull { it.id == p.id }
    if (existing?.direction == "sent") checks += VoucherCheck(false, "You signed this voucher yourself", blocking = true)
    else if (existing != null) checks += VoucherCheck(false, "Already accepted on this phone", blocking = true)

    val ageH = (System.currentTimeMillis() - p.ts) / 3_600_000.0
    if (ageH > 72) checks += VoucherCheck(false, "Signed ${Math.round(ageH / 24)} days ago")
    if (p.risk == "H") checks += VoucherCheck(false, "Buyer's own safety check flagged this as high risk")

    return Scan(voucher = v, checks = checks, ms = ms())
}

@Composable
fun CollectScreen(me: Profile, incoming: String?, onIncomingHandled: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Scan?>(null) }
    var accepted by remember { mutableStateOf(false) }
    var showShopQr by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }

    fun check(code: String) {
        accepted = false
        note = null
        result = inspect(code, me)
    }

    // Opened from a firepay://voucher?c=... link.
    LaunchedEffect(incoming) {
        if (incoming != null) {
            check(incoming)
            onIncomingHandled()
        }
    }

    fun accept() {
        val v = result?.voucher ?: return
        scope.launch {
            FirePayApp.store.putLedger(
                LedgerEntry(
                    id = v.payload.id,
                    direction = "received",
                    code = v.code,
                    hash = v.hash,
                    payload = v.payload,
                    status = "pending",
                    createdAt = System.currentTimeMillis(),
                ),
            )
            accepted = true
        }
    }

    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                ScreenTitle("Collect a voucher", "Scan the buyer's QR. Checking it needs no internet.")
            }
            QuietButton(if (showShopQr) "Hide" else "My shop QR", { showShopQr = !showShopQr })
        }

        if (showShopQr) {
            Panel {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QrImage(Upi.shopLink(me.upi, me.name), 240.dp, "Your UPI QR")
                    Text(
                        "A standard UPI QR. Buyers scan it to fill in your name and UPI ID, online or offline.",
                        color = FP.Muted,
                        fontSize = 15.sp,
                        fontFamily = BodyFamily,
                    )
                }
            }
        }

        val r = result
        when {
            r == null || accepted -> {
                if (accepted && r?.voucher != null) {
                    VoucherSlip(r.voucher.payload, SlipCopy.SHOP, stamp = { Stamp("Received") }) {
                        Text("Added to today's khata. It syncs and settles when you're online.", color = FP.Muted, fontSize = 15.sp, fontFamily = BodyFamily)
                    }
                }
                PrimaryButton(
                    "Scan buyer's QR",
                    { scanQr(context, ::check) { note = it } },
                    Modifier.fillMaxWidth(),
                    icon = Icons.Outlined.QrCodeScanner,
                )
                Field(
                    "Or paste a voucher code",
                    pasted,
                    { pasted = it.trim() },
                    placeholder = "FPV1.…",
                    trailing = {
                        IconButton(onClick = {
                            scope.launch {
                                clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.let { pasted = it.trim() }
                            }
                        }) { Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste", tint = FP.Ink) }
                    },
                )
                if (pasted.isNotEmpty()) {
                    QuietButton("Check this code", {
                        check(pasted)
                        pasted = ""
                    }, Modifier.fillMaxWidth())
                }
                note?.let { Text(it, color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily) }
            }

            r.error != null -> {
                Panel(borderColor = FP.Stamp) {
                    Stamp("Rejected", bad = true)
                    Text(r.error, color = FP.Stamp, fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = BodyFamily, modifier = Modifier.padding(top = 12.dp))
                    Text("Don't hand over goods for this code. Ask the buyer to make a fresh voucher.", color = FP.Muted, fontFamily = BodyFamily)
                }
                PrimaryButton("Scan again", { result = null }, Modifier.fillMaxWidth())
            }

            r.voucher != null -> {
                val blocked = r.checks.any { it.blocking }
                VoucherSlip(
                    r.voucher.payload,
                    SlipCopy.SHOP,
                    stamp = { Stamp(if (blocked) "Problem" else "Verified offline", bad = blocked) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        r.checks.forEach { c ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(
                                    if (c.ok) Icons.Outlined.Check else Icons.Outlined.Close,
                                    contentDescription = if (c.ok) "Pass" else "Problem",
                                    tint = if (c.ok) FP.Ok else FP.Stamp,
                                    modifier = Modifier
                                        .padding(top = 3.dp)
                                        .size(18.dp),
                                )
                                Text(c.text, fontSize = 16.sp, fontFamily = BodyFamily, color = FP.Text)
                            }
                        }
                        Text("Checked on this phone in ${r.ms} ms.", color = FP.Muted, fontSize = 13.sp, fontFamily = BodyFamily)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("Cancel", { result = null }, Modifier.weight(1f))
                    PrimaryButton("Accept ${rupees(r.voucher.payload.amt)}", ::accept, Modifier.weight(1f), enabled = !blocked)
                }
            }
        }
    }
}
