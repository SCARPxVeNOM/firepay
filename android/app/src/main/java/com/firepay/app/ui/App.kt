package com.firepay.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.FirePayApp
import com.firepay.app.ai.DeviceModel
import com.firepay.app.ai.Hybrid
import com.firepay.app.core.Upi
import com.firepay.app.data.Account
import com.firepay.app.data.Connectivity
import com.firepay.app.data.Profile
import com.firepay.app.data.Sync
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    PAY("Pay", Icons.Outlined.QrCode2),
    COLLECT("Collect", Icons.Outlined.QrCodeScanner),
    KHATA("Khata", Icons.Outlined.MenuBook),
    SETTLE("Settle", Icons.Outlined.AccountBalanceWallet),
}

@Composable
fun FirePayRoot(incomingCode: StateFlow<String?>, onCodeHandled: () -> Unit) {
    val state by FirePayApp.store.state.collectAsState()
    val profile = state.profile?.takeIf { it.uid == Firebase.auth.currentUser?.uid }

    if (profile == null) {
        Onboarding()
        return
    }

    val online by Connectivity.online.collectAsState()
    LaunchedEffect(online, profile) {
        // Vouchers made offline go up as soon as there is signal, then every 15 s while online.
        while (online) {
            runCatching { Sync.syncLedger(profile) }
            delay(15_000)
        }
    }
    LaunchedEffect(Unit) { Hybrid.refreshDeviceStatus() }

    var tab by rememberSaveable { mutableStateOf(Tab.PAY) }
    val code by incomingCode.collectAsState()
    LaunchedEffect(code) { if (code != null) tab = Tab.COLLECT }

    Scaffold(
        containerColor = FP.Ground,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { Header(profile) },
        bottomBar = {
            NavigationBar(containerColor = FP.Ground, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label, fontFamily = BodyFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = FP.Ink,
                            selectedTextColor = FP.Ink,
                            indicatorColor = FP.Ink.copy(alpha = 0.1f),
                            unselectedIconColor = FP.Muted,
                            unselectedTextColor = FP.Muted,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .imePadding(),
        ) {
            when (tab) {
                Tab.PAY -> PayScreen(profile)
                Tab.COLLECT -> CollectScreen(profile, code, onCodeHandled)
                Tab.KHATA -> KhataScreen()
                Tab.SETTLE -> SettleScreen(profile)
            }
        }
    }
}

@Composable
private fun Header(profile: Profile) {
    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("FirePay", style = FpText.display.copy(fontSize = 30.sp, lineHeight = 30.sp))
            Text("${profile.name}, ${profile.upi}", color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        StatusStrip()
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = FP.Rule)
    }
}

/** Network and Gemini Nano state, always visible: the whole app is about which of the two is doing the work. */
@Composable
private fun StatusStrip() {
    val online by Connectivity.online.collectAsState()
    val device by Hybrid.device.collectAsState()
    val scope = rememberCoroutineScope()
    val (text, tone) = when (val d = device) {
        DeviceModel.Available -> "Gemini Nano ready" to FP.Device
        is DeviceModel.Downloading ->
            (if (d.total > 0) "Downloading Nano ${d.bytes * 100 / d.total}%" else "Downloading Nano…") to FP.Warn
        DeviceModel.Downloadable -> "Nano not downloaded" to FP.Muted
        DeviceModel.Checking -> "Checking device…" to FP.Muted
        DeviceModel.Unavailable -> "No on-device model: cloud fallback" to FP.Muted
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StatusItem(if (online) Icons.Outlined.Wifi else Icons.Outlined.WifiOff, if (online) "Online" else "Offline", if (online) FP.Ok else FP.Stamp)
        StatusItem(Icons.Outlined.Memory, text, tone)
        if (device == DeviceModel.Downloadable) {
            Text(
                "Enable on-device AI",
                color = FP.Ink,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                fontFamily = BodyFamily,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { scope.launch { Hybrid.downloadDeviceModel() } },
            )
        }
    }
}

@Composable
private fun StatusItem(icon: ImageVector, text: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        Text(text, color = color, fontSize = 14.sp, fontFamily = BodyFamily, fontWeight = FontWeight.Medium)
    }
}

// ---------- onboarding ----------

@Composable
private fun Onboarding() {
    val online by Connectivity.online.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    var upi by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier
            .fillMaxSize()
            .background(FP.Ground)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("FirePay", style = FpText.display.copy(fontSize = 64.sp, lineHeight = 60.sp))
        Spacer(Modifier.height(12.dp))
        Text(
            "Pay at the kirana even when there's no signal. You hand over a signed voucher now and settle it over UPI when you're back online.",
            fontSize = 19.sp,
            lineHeight = 26.sp,
            fontFamily = BodyFamily,
            color = FP.Text,
        )
        Spacer(Modifier.height(28.dp))
        Field("Your name", name, { name = it.take(60) }, capitalization = KeyboardCapitalization.Words)
        Spacer(Modifier.height(14.dp))
        Field("Your UPI ID", upi, { upi = it.trim() }, placeholder = "name@okbank", keyboard = KeyboardType.Email)
        Spacer(Modifier.height(4.dp))
        Text(
            "Shopkeepers get paid at this ID when your vouchers are settled. FirePay never moves money itself.",
            fontSize = 14.sp,
            color = FP.Muted,
            fontFamily = BodyFamily,
        )
        if (err != null) {
            Spacer(Modifier.height(10.dp))
            Text(err!!, color = FP.Stamp, fontFamily = BodyFamily)
        }
        Spacer(Modifier.height(18.dp))
        PrimaryButton(
            if (busy) "Creating your signing key…" else "Set up this phone",
            onClick = {
                busy = true
                err = null
                scope.launch {
                    try {
                        Account.create(name, upi)
                    } catch (e: Exception) {
                        err = "Setup failed: ${e.message}"
                        busy = false
                    }
                }
            },
            enabled = !busy && online && name.isNotBlank() && Upi.isValid(upi),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!online) {
            Spacer(Modifier.height(8.dp))
            Text("First-time setup needs internet once. After that FirePay works offline.", color = FP.Stamp, fontSize = 15.sp, fontFamily = BodyFamily)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "This creates a signing key in this phone's secure hardware. Only its public half is shared, so shops can check your vouchers are genuine.",
            fontSize = 14.sp,
            color = FP.Muted,
            fontFamily = BodyFamily,
        )
    }
}

// ---------- shared form pieces ----------

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    minLines: Int = 1,
    textStyle: TextStyle = TextStyle(fontFamily = BodyFamily, fontSize = 18.sp, color = FP.Text),
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label, fontFamily = BodyFamily) },
        placeholder = placeholder?.let { { Text(it, fontFamily = BodyFamily, color = FP.Muted) } },
        singleLine = minLines == 1,
        minLines = minLines,
        textStyle = textStyle,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = FP.Paper,
            unfocusedContainerColor = FP.Paper,
            focusedBorderColor = FP.Ink,
            unfocusedBorderColor = FP.Rule,
            focusedLabelColor = FP.Ink,
            cursorColor = FP.Ink,
        ),
    )
}

/** Scrolling screen body with the standard gutters. */
@Composable
fun ScreenColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(PaddingValues(horizontal = 18.dp, vertical = 18.dp)),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        content = content,
    )
}
