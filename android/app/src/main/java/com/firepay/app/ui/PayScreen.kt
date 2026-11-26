package com.firepay.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.FirePayApp
import com.firepay.app.ai.BillPhoto
import com.firepay.app.ai.BillPhotoRead
import com.firepay.app.ai.BillReader
import com.firepay.app.ai.Engine
import com.firepay.app.ai.RiskGate
import com.firepay.app.ai.RiskReport
import com.firepay.app.ai.Timed
import com.firepay.app.core.Crypto
import com.firepay.app.core.ParsedBill
import com.firepay.app.core.Payee
import com.firepay.app.core.Payer
import com.firepay.app.core.RiskInput
import com.firepay.app.core.RiskLevel
import com.firepay.app.core.SentPayment
import com.firepay.app.core.SignedVoucher
import com.firepay.app.core.Upi
import com.firepay.app.core.VoucherItem
import com.firepay.app.core.VoucherPayload
import com.firepay.app.core.Vouchers
import com.firepay.app.core.formatQty
import com.firepay.app.core.rupees
import com.firepay.app.core.toPaise
import com.firepay.app.data.Config
import com.firepay.app.data.Connectivity
import com.firepay.app.data.DeviceKey
import com.firepay.app.data.KnownMerchant
import com.firepay.app.data.LedgerEntry
import com.firepay.app.data.Profile
import com.firepay.app.data.RiskNote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class Draft(
    val bill: ParsedBill,
    val engine: Engine,
    val ms: Long,
    val payeeUpi: String? = null,
    val payeeUid: String? = null,
)

private val EXAMPLES = listOf("₹180 Ramesh Kirana, 2 doodh 1 bread", "Sharma chai stall ko 40 rupay, 2 chai", "dedh sau auto wale Raju ko")

private fun amountText(rupeeAmount: Double) = if (rupeeAmount <= 0) "" else formatQty(rupeeAmount)

@Composable
fun PayScreen(me: Profile) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = FirePayApp.store
    val storeState by store.state.collectAsState()
    val online by Connectivity.online.collectAsState()

    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<Draft?>(null) }
    var amountField by remember { mutableStateOf("") }
    var risk by remember { mutableStateOf<RiskReport?>(null) }
    var receipt by remember { mutableStateOf<Timed<BillPhotoRead>?>(null) }
    var receiptErr by remember { mutableStateOf<String?>(null) }
    var override by remember { mutableStateOf(false) }
    var issued by remember { mutableStateOf<SignedVoucher?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    fun runRisk(d: Draft, noteText: String = text) {
        scope.launch {
            busy = "Checking safety on this phone…"
            val s = store.state.value
            risk = RiskGate.assess(
                RiskInput(
                    amountPaise = toPaise(d.bill.amount),
                    payee = d.bill.payee,
                    history = s.ledger.filter { it.direction == "sent" }.map { SentPayment(it.payload.amt, it.payload.ts) },
                    merchants = s.merchants.map { it.name },
                    maxVoucherPaise = Config.long("offline_voucher_max_inr") * 100,
                    dailyCapPaise = Config.long("offline_daily_cap_inr") * 100,
                    amountMultiplier = Config.double("risk_amount_multiplier"),
                ),
                noteText,
            )
            busy = null
        }
    }

    fun makeDraft(input: String = text) {
        if (input.isBlank()) return
        scope.launch {
            busy = "Reading your bill…"
            risk = null
            receipt = null
            receiptErr = null
            override = false
            val r = BillReader.read(input)
            val known = store.state.value.merchants.firstOrNull { it.name.equals(r.value.payee, ignoreCase = true) }
            var bill = r.value
            val prev = draft
            // A payee picked from a scanned UPI QR wins over whatever the text says.
            if (prev?.payeeUpi != null && bill.payee.isBlank()) bill = bill.copy(payee = prev.bill.payee)
            val d = Draft(bill, r.engine, r.ms, prev?.payeeUpi ?: known?.upi, known?.uid)
            draft = d
            amountField = amountText(bill.amount)
            busy = null
            runRisk(d, input)
        }
    }

    fun edit(transform: (ParsedBill) -> ParsedBill) {
        draft = draft?.let { it.copy(bill = transform(it.bill)) }
        risk = null
    }

    fun approve() {
        val d = draft ?: return
        val r = risk ?: return
        scope.launch {
            busy = "Signing voucher…"
            val payload = VoucherPayload(
                id = Crypto.randomId(),
                ts = System.currentTimeMillis(),
                seq = store.nextSeq(),
                dev = store.deviceId(),
                payer = Payer(me.uid, me.name, me.upi, me.publicKey),
                payee = Payee(d.bill.payee, d.payeeUpi, d.payeeUid),
                amt = toPaise(d.bill.amount),
                items = d.bill.items.map { VoucherItem(it.name, it.qty) },
                note = d.bill.note,
                risk = r.level.name,
            )
            val signed = Vouchers.sign(payload, DeviceKey.privateKey())
            store.putLedger(
                LedgerEntry(
                    id = payload.id,
                    direction = "sent",
                    code = signed.code,
                    hash = signed.hash,
                    payload = payload,
                    status = "pending",
                    createdAt = payload.ts,
                    risk = RiskNote(r.level.name, r.signals.map { it.message }, r.engine.name),
                    receiptTotal = receipt?.value?.total,
                ),
            )
            if (payload.payee.name.isNotBlank()) {
                store.rememberMerchant(KnownMerchant(payload.payee.name, payload.payee.upi, payload.payee.uid, payload.ts))
            }
            issued = signed
            busy = null
        }
    }

    fun reset() {
        issued = null
        draft = null
        risk = null
        receipt = null
        receiptErr = null
        text = ""
    }

    // ---------- inputs from other apps: voice, scanner, camera ----------

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val heard = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!heard.isNullOrBlank()) {
            text = heard
            makeDraft(heard)
        }
    }

    fun listen() {
        note = null
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say the bill, like \"180 rupay Ramesh Kirana\"")
        try {
            voice.launch(intent)
        } catch (e: ActivityNotFoundException) {
            note = "This phone has no speech recognizer. Type the bill instead."
        }
    }

    fun readPhoto(uri: Uri) {
        val d = draft ?: return
        scope.launch {
            receiptErr = null
            busy = "Reading the bill photo…"
            try {
                receipt = BillPhoto.read(loadBitmap(context, uri), d.bill.amount)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                receiptErr = if (Connectivity.online.value) "Couldn't read that photo: ${e.message?.take(120)}"
                else "You're offline and this phone has no image model. Try again when you have signal."
            }
            busy = null
        }
    }

    var pendingPhoto by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        pendingPhoto?.takeIf { ok }?.let(::readPhoto)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::readPhoto)
    }

    fun scanShop() = scanQr(
        context,
        onResult = { raw ->
            val p = Upi.parseQr(raw)
            if (p == null) {
                note = "That isn't a UPI QR."
                return@scanQr
            }
            scope.launch { store.rememberMerchant(KnownMerchant(p.name, p.upi, null, System.currentTimeMillis())) }
            draft = draft?.let { it.copy(payeeUpi = p.upi, bill = it.bill.copy(payee = p.name)) }
                ?: Draft(ParsedBill(0.0, p.name, emptyList(), "", emptyList()), Engine.RULES, 0, payeeUpi = p.upi)
            risk = null
            note = "Paying ${p.name} (${p.upi})"
        },
        onError = { note = it },
    )

    // ---------- issued: show the QR ----------

    issued?.let { v ->
        ScreenColumn {
            Text("Show this to the shopkeeper", style = FpText.display.copy(fontSize = 30.sp, lineHeight = 32.sp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QrImage(v.code, 300.dp, "Voucher for ${rupees(v.payload.amt)} to ${v.payload.payee.name}")
            }
            VoucherSlip(v.payload, SlipCopy.BUYER, stamp = { Stamp("Signed") }) {
                Text("Saved on this phone. It settles over UPI next time you're online.", color = FP.Muted, fontSize = 15.sp, fontFamily = BodyFamily)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Copy", { copyText(context, "FirePay voucher", v.code) }, Modifier.weight(1f), icon = Icons.Outlined.ContentCopy)
                QuietButton("Share", { shareText(context, "Send voucher", v.code) }, Modifier.weight(1f), icon = Icons.Outlined.Share)
            }
            PrimaryButton("Done", ::reset, Modifier.fillMaxWidth(), icon = Icons.Outlined.Check)
        }
        return
    }

    // ---------- compose ----------

    val capped = risk?.signals?.any { it.kind == "cap" } == true
    val receiptMatch = receipt != null && draft != null && BillPhoto.matches(receipt!!.value, draft!!.bill.amount)

    ScreenColumn {
        ScreenTitle("What are you paying for?", "Say it or type it the way you'd tell the shopkeeper. Hinglish is fine.")

        Field(
            "Bill",
            text,
            { text = it },
            placeholder = "₹180 Ramesh Kirana, 2 milk 1 bread",
            minLines = 3,
            textStyle = TextStyle(fontFamily = BodyFamily, fontSize = 19.sp, color = FP.Text),
            trailing = {
                IconButton(onClick = ::listen, modifier = Modifier.semantics { contentDescription = "Speak the bill" }) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, tint = FP.Ink)
                }
            },
        )
        if (note != null) Text(note!!, color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EXAMPLES.forEach { ex ->
                Text(
                    ex,
                    color = FP.Ink,
                    fontSize = 14.sp,
                    fontFamily = BodyFamily,
                    modifier = Modifier
                        .border(1.dp, FP.Rule, RoundedCornerShape(50))
                        .clickable {
                            text = ex
                            makeDraft(ex)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Make voucher", { makeDraft() }, Modifier.weight(1f), enabled = text.isNotBlank() && busy == null)
            QuietButton("Shop QR", ::scanShop, icon = Icons.Outlined.QrCodeScanner)
        }

        busy?.let { Text(it, color = FP.Ink, fontFamily = BodyFamily, fontSize = 17.sp) }

        // ---------- review ----------
        draft?.let { d ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Check the voucher", fontWeight = FontWeight.Bold, fontSize = 19.sp, fontFamily = BodyFamily)
                if (d.ms > 0) EngineChip(d.engine, d.ms)
            }
            VoucherSlip(
                VoucherPayload(
                    id = "",
                    ts = System.currentTimeMillis(),
                    seq = 0,
                    dev = "",
                    payer = Payer(me.uid, me.name, me.upi, ""),
                    payee = Payee(d.bill.payee, d.payeeUpi),
                    amt = toPaise(d.bill.amount),
                    items = d.bill.items.map { VoucherItem(it.name, it.qty) },
                    note = d.bill.note,
                ),
                SlipCopy.BUYER,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Paying", d.bill.payee, { v -> edit { it.copy(payee = v) } }, Modifier.weight(1f))
                Field(
                    "Amount ₹",
                    amountField,
                    { v ->
                        amountField = v.filter { it.isDigit() || it == '.' }
                        edit { it.copy(amount = amountField.toDoubleOrNull() ?: 0.0) }
                    },
                    Modifier.weight(0.7f),
                    keyboard = KeyboardType.Decimal,
                )
            }

            if (risk == null && busy == null) {
                QuietButton("Run safety check", { runRisk(d) }, Modifier.fillMaxWidth(), enabled = d.bill.amount > 0)
            }

            risk?.let { r -> RiskPanel(r) { s -> edit { it.copy(payee = s) } } }

            // receipt check
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Match against the bill photo", fontWeight = FontWeight.Bold, fontFamily = BodyFamily, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        val uri = newPhotoUri(context)
                        pendingPhoto = uri
                        camera.launch(uri)
                    }) { Icon(Icons.Outlined.CameraAlt, contentDescription = "Take a photo of the bill", tint = FP.Ink) }
                    IconButton(onClick = {
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Icon(Icons.Outlined.Image, contentDescription = "Choose a bill photo", tint = FP.Ink) }
                }
                receipt?.let { rc ->
                    val total = formatQty(rc.value.total)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (receiptMatch) "Bill total ₹$total matches" else "Bill says ₹$total, voucher is ₹${formatQty(d.bill.amount)}",
                            color = if (receiptMatch) FP.Ok else FP.Stamp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = BodyFamily,
                        )
                        EngineChip(rc.engine, rc.ms)
                    }
                    if (rc.value.lineItems.isNotEmpty()) {
                        Text(
                            rc.value.lineItems.joinToString(", ") { "${formatQty(it.qty)} ${it.name} ₹${formatQty(it.amount)}" },
                            color = FP.Muted,
                            fontSize = 15.sp,
                            fontFamily = BodyFamily,
                        )
                    }
                    if (!receiptMatch) {
                        Text(
                            "Use ₹$total",
                            color = FP.Ink,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline,
                            fontFamily = BodyFamily,
                            modifier = Modifier.clickable {
                                amountField = total
                                edit { it.copy(amount = rc.value.total) }
                            },
                        )
                    }
                }
                receiptErr?.let { Text(it, color = FP.Stamp, fontSize = 15.sp, fontFamily = BodyFamily) }
                if (receipt == null && receiptErr == null && !online) {
                    Text("Reading handwriting needs signal; the voucher works without it.", color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily)
                }
            }

            if (risk?.level == RiskLevel.H && !capped) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.clickable { override = !override }) {
                    Checkbox(override, { override = it }, colors = CheckboxDefaults.colors(checkedColor = FP.Stamp))
                    Text(
                        "I know who I'm paying and nobody is pressuring me to send this.",
                        fontSize = 16.sp,
                        fontFamily = BodyFamily,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            val r = risk
            PrimaryButton(
                "Approve and show QR",
                ::approve,
                Modifier.fillMaxWidth(),
                enabled = r != null && busy == null && !capped && d.bill.amount > 0 && d.bill.payee.isNotBlank() &&
                    (r.level != RiskLevel.H || override),
            )
        }
    }
}

@Composable
private fun RiskPanel(r: RiskReport, onSuggestion: (String) -> Unit) {
    val tone = when (r.level) {
        RiskLevel.H -> FP.Stamp
        RiskLevel.M -> FP.Warn
        RiskLevel.L -> FP.Ok
    }
    Panel(borderColor = tone) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (r.level == RiskLevel.L) Icons.Outlined.GppGood else Icons.Outlined.GppMaybe, contentDescription = null, tint = tone)
                Text(
                    when (r.level) {
                        RiskLevel.L -> "Low risk"
                        RiskLevel.M -> "Medium risk"
                        RiskLevel.H -> "High risk"
                    },
                    color = tone,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    fontFamily = BodyFamily,
                )
            }
            EngineChip(r.engine, r.ms.takeIf { it > 0 })
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (r.signals.isEmpty()) {
                Text("Amount, payee and note look normal for you.", color = FP.Muted, fontSize = 16.sp, fontFamily = BodyFamily)
            }
            r.signals.forEach { s ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.message, fontSize = 16.sp, fontFamily = BodyFamily)
                    s.suggestion?.let { sug ->
                        Text(
                            "Use $sug",
                            color = FP.Ink,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline,
                            fontFamily = BodyFamily,
                            modifier = Modifier.clickable { onSuggestion(sug) },
                        )
                    }
                }
            }
            Text("Your spending history never leaves this phone for this check.", color = FP.Muted, fontSize = 13.sp, fontFamily = BodyFamily)
        }
    }
}
