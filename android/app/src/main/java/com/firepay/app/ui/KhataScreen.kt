package com.firepay.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.FirePayApp
import com.firepay.app.ai.AiLog
import com.firepay.app.core.rupees
import com.firepay.app.data.LedgerEntry

@Composable
fun KhataScreen() {
    val state by FirePayApp.store.state.collectAsState()
    val events by AiLog.events.collectAsState()
    val rows = state.ledger
    val pending = rows.count { it.status == "pending" }

    ScreenColumn {
        ScreenTitle(
            "Khata on this phone",
            if (pending > 0) "$pending voucher${if (pending > 1) "s" else ""} waiting for signal to sync." else "Everything on this phone is synced.",
        )
        if (rows.isEmpty()) {
            Text("No vouchers yet. Make one from the Pay tab, or scan one in Collect.", fontSize = 18.sp, fontFamily = BodyFamily)
        }

        listOf(
            Triple("Received", rows.filter { it.direction == "received" }, "+"),
            Triple("Paid", rows.filter { it.direction == "sent" }, "−"),
        ).forEach { (title, list, sign) ->
            if (list.isNotEmpty()) {
                Column {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp, fontFamily = BodyFamily)
                        Text(rupees(list.sumOf { it.payload.amt }), color = FP.Muted, fontSize = 17.sp, fontFamily = BodyFamily)
                    }
                    HorizontalDivider(color = FP.Rule, modifier = Modifier.padding(top = 6.dp))
                    list.forEach { r ->
                        LedgerRow(r, sign)
                        HorizontalDivider(color = FP.Rule)
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Where the AI ran", fontWeight = FontWeight.Bold, fontSize = 19.sp, fontFamily = BodyFamily)
            Text("Every AI step since the app opened, newest first.", color = FP.Muted, fontSize = 15.sp, fontFamily = BodyFamily)
            if (events.isEmpty()) Text("Nothing yet.", fontSize = 15.sp, fontFamily = BodyFamily, modifier = Modifier.padding(top = 6.dp))
            events.forEach { e ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            e.task.label + if (e.ok) "" else " (failed)",
                            color = if (e.ok) FP.Text else FP.Stamp,
                            fontSize = 16.sp,
                            fontFamily = BodyFamily,
                        )
                        e.detail?.let { Text(it, color = FP.Muted, fontSize = 13.sp, fontFamily = BodyFamily, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    EngineChip(e.engine, e.ms)
                }
                HorizontalDivider(color = FP.Rule)
            }
        }
    }
}

@Composable
private fun LedgerRow(r: LedgerEntry, sign: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (r.status) {
            "pending" -> Icon(Icons.Outlined.Schedule, contentDescription = "Waiting to sync", tint = FP.Warn, modifier = Modifier.size(18.dp))
            "synced" -> Icon(Icons.Outlined.CloudDone, contentDescription = "Synced", tint = FP.Ok, modifier = Modifier.size(18.dp))
            else -> Icon(Icons.Outlined.DoneAll, contentDescription = "Settled", tint = FP.Ok, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (r.direction == "sent") r.payload.payee.name else r.payload.payer.name,
                    fontWeight = FontWeight.Medium,
                    fontSize = 17.sp,
                    fontFamily = BodyFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                r.risk?.takeIf { it.level != "L" }?.let {
                    Text(if (it.level == "H") "high risk" else "check", color = FP.Stamp, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = BodyFamily)
                }
            }
            Text(
                slipTime(r.payload.ts) + if (r.payload.note.isNotBlank()) ", ${r.payload.note}" else "",
                color = FP.Muted,
                fontSize = 14.sp,
                fontFamily = BodyFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(sign + rupees(r.payload.amt), style = FpText.amount(26.sp))
    }
}
