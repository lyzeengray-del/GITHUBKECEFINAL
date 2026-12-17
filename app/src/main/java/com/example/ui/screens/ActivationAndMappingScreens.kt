package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.input.KeyboardType
import com.example.model.ActivationMethod
import com.example.model.AppLanguage
import com.example.model.GameProfile
import com.example.model.NovaAdbPhase
import com.example.model.NovaAdbStatus
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCarbon
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngEmerald
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import com.example.ui.theme.LvngVoid
import kotlinx.coroutines.launch

@Composable
fun ActivationScreen(
    currentMethod: ActivationMethod,
    isShizukuInstalled: Boolean,
    isShizukuRunning: Boolean,
    isShizukuPermitted: Boolean,
    novaAdbStatus: NovaAdbStatus = NovaAdbStatus(),
    openPairingInputSignal: Int = 0,
    language: AppLanguage,
    onRequestShizukuPermission: () -> Unit,
    onSelectActivation: (ActivationMethod) -> Unit,
    onStartNovaPairing: () -> Unit = {},
    onStopNovaPairing: () -> Unit = {},
    onSubmitNovaPairingCode: (String) -> Unit = {},
    onConnectNovaAdb: () -> Unit = {},
    onDisconnectNovaAdb: () -> Unit = {},
    onRefreshNovaStatus: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isId = language == AppLanguage.ID
    var showShizukuInstructionsDialog by remember { mutableStateOf(false) }
    var showNovaInstructionsDialog by remember { mutableStateOf(false) }
    var showShizukuMissingDialog by remember { mutableStateOf(false) }
    var showPairingCodeDialog by remember { mutableStateOf(false) }
    var pairingCodeInput by remember { mutableStateOf("") }

    LaunchedEffect(openPairingInputSignal) {
        if (openPairingInputSignal > 0) {
            showPairingCodeDialog = true
        }
    }

    LaunchedEffect(novaAdbStatus.phase) {
        if (novaAdbStatus.phase == NovaAdbPhase.PAIRING_SUCCEEDED_CONNECTING ||
            novaAdbStatus.phase == NovaAdbPhase.ACTIVE
        ) {
            showPairingCodeDialog = false
            pairingCodeInput = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LvngVoid)
            .statusBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("activation_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Kembali",
                    tint = LvngTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (isId) "Aktivasi" else "Activation",
                style = MaterialTheme.typography.titleLarge,
                color = LvngTextPrimary,
                fontWeight = FontWeight.Bold
            )
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Card 1: A. Via Shizuku
            item {
                val shizukuReady = isShizukuRunning && isShizukuPermitted
                val shizukuStatusMsg = when {
                    shizukuReady ->
                        if (isId) "Shizuku aktif & Nova Touch udah diizinin" else "Shizuku active & allowed"
                    isShizukuRunning ->
                        if (isId) "Shizuku nyala, tinggal pencet tombol buat izinin" else "Shizuku running, tap to allow Nova Touch"
                    isShizukuInstalled ->
                        if (isId) "Shizuku belum aktif, nyalain dulu di app Shizuku" else "Shizuku installed but not running"
                    else ->
                        if (isId) "Shizuku belum kepasang di HP ini" else "Shizuku not installed"
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(
                            1.dp,
                            if (shizukuReady && currentMethod != ActivationMethod.WIRELESS_ADB) {
                                LvngEmerald.copy(alpha = 0.5f)
                            } else {
                                LvngBorderSubtle
                            },
                            RoundedCornerShape(18.dp)
                        )
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Via Shizuku",
                            style = MaterialTheme.typography.titleLarge,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        if (shizukuReady) {
                            Text(
                                text = if (isId) "Siap" else "Ready",
                                style = MaterialTheme.typography.labelMedium,
                                color = LvngEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = shizukuStatusMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (shizukuReady) LvngEmerald else LvngTextSecondary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                when {
                                    isShizukuRunning && !isShizukuPermitted -> {
                                        onRequestShizukuPermission()
                                    }
                                    shizukuReady -> {
                                        onSelectActivation(ActivationMethod.SHIZUKU)
                                    }
                                    isShizukuInstalled -> {
                                        val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                        if (launch != null) context.startActivity(launch)
                                    }
                                    else -> {
                                        showShizukuMissingDialog = true
                                    }
                                }
                            },
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (shizukuReady) LvngEmerald else LvngCrimson
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("activation_shizuku_start")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    shizukuReady -> if (isId) "Aktif" else "Active"
                                    isShizukuRunning -> if (isId) "Izinkan Shizuku" else "Allow Shizuku"
                                    isShizukuInstalled -> if (isId) "Buka Shizuku" else "Open Shizuku"
                                    else -> "Start"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = { showShizukuInstructionsDialog = true },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("activation_shizuku_help")
                        ) {
                            Text(
                                text = if (isId) "Panduan" else "Guide",
                                style = MaterialTheme.typography.labelLarge,
                                color = LvngTextPrimary
                            )
                        }
                    }
                }
            }

            // Card 2: B. Via Nova Touch (Standalone Wireless Debugging Android 11–16)
            item {
                val isPairingFound = novaAdbStatus.isPairingServiceFound
                val isSearching = novaAdbStatus.isPairingSearching
                val isBusy = novaAdbStatus.phase == NovaAdbPhase.PAIRING_IN_PROGRESS ||
                    novaAdbStatus.phase == NovaAdbPhase.PAIRING_SUCCEEDED_CONNECTING ||
                    novaAdbStatus.phase == NovaAdbPhase.CONNECTED_STARTING_SERVICE

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(
                            1.dp,
                            if (novaAdbStatus.isReady) LvngEmerald.copy(alpha = 0.55f) else LvngBorderSubtle,
                            RoundedCornerShape(18.dp)
                        )
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Via Nova Touch",
                            style = MaterialTheme.typography.titleLarge,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            onClick = onRefreshNovaStatus,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("activation_nova_refresh")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Periksa status Wireless Debugging",
                                tint = LvngTextSecondary
                            )
                        }
                    }

                    Text(
                        text = if (isId) {
                            "Pairing & aktivasi ADB langsung dari Nova Touch (Android 11–16), tanpa Shizuku dan tanpa PC."
                        } else {
                            "Direct Wireless Debugging ADB pairing inside Nova Touch (Android 11–16), no Shizuku or PC required."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LvngTextSecondary
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // 4 Real Verified Status Rows
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0E1012))
                            .border(1.dp, LvngBorderSubtle, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        NovaAdbStatusRow(
                            label = "Wireless Debugging",
                            value = if (novaAdbStatus.isWirelessDebuggingEnabled) "Aktif" else "Tidak aktif",
                            isPositive = novaAdbStatus.isWirelessDebuggingEnabled,
                            tag = "nova_status_wireless_debugging"
                        )
                        NovaAdbStatusRow(
                            label = "Pairing",
                            value = if (novaAdbStatus.isPairingSucceeded) "Berhasil" else "Belum terhubung",
                            isPositive = novaAdbStatus.isPairingSucceeded,
                            tag = "nova_status_pairing"
                        )
                        NovaAdbStatusRow(
                            label = "ADB Connection",
                            value = if (novaAdbStatus.isAdbConnected) "Terhubung" else "Terputus",
                            isPositive = novaAdbStatus.isAdbConnected,
                            tag = "nova_status_adb_connection"
                        )
                        NovaAdbStatusRow(
                            label = "Layanan Nova Touch",
                            value = if (novaAdbStatus.isServiceActive) "Aktif" else "Tidak aktif",
                            isPositive = novaAdbStatus.isServiceActive,
                            tag = "nova_status_service"
                        )
                    }

                    if (!novaAdbStatus.lastError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = novaAdbStatus.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngCrimson,
                            modifier = Modifier.testTag("nova_adb_error_text")
                        )
                    } else if (novaAdbStatus.statusDetail.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = novaAdbStatus.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (novaAdbStatus.isReady) LvngEmerald else LvngAmber,
                            modifier = Modifier.testTag("nova_adb_detail_text")
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { showNovaInstructionsDialog = true },
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("activation_wireless_instructions")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = LvngTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isId) "Cara Pasang" else "Instructions",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = LvngTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                    }.onFailure {
                                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                                    }
                                },
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("activation_wireless_pairing")
                            ) {
                                Icon(Icons.Filled.Link, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Opsi Developer",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (!novaAdbStatus.isReady) {
                            if (!isSearching) {
                                Button(
                                    onClick = onStartNovaPairing,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(24.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("activation_nova_start_pairing")
                                ) {
                                    Icon(Icons.Filled.Key, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (novaAdbStatus.isPairingSucceeded) "Pairing Ulang" else "Mulai Pairing",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Button(
                                        onClick = { showPairingCodeDialog = true },
                                        shape = RoundedCornerShape(24.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isPairingFound) LvngEmerald else LvngCrimson
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("activation_nova_enter_code")
                                    ) {
                                        Icon(Icons.Filled.Key, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isPairingFound) "Masukkan Kode Pairing" else "Input Kode",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = onStopNovaPairing,
                                        shape = RoundedCornerShape(24.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("activation_nova_stop_pairing")
                                    ) {
                                        Icon(Icons.Filled.Stop, contentDescription = "Hentikan pencarian", tint = LvngTextPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }

                            if (novaAdbStatus.isPairingSucceeded) {
                                Button(
                                    onClick = onConnectNovaAdb,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(24.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = LvngEmerald),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("activation_nova_connect")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (isBusy) "Menghubungkan..." else "Hubungkan Nova Touch",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = onDisconnectNovaAdb,
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = LvngEmerald),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("activation_nova_disconnect")
                            ) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Via Nova Touch Aktif (Putuskan)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPairingCodeDialog) {
        val isSubmitting = novaAdbStatus.phase == NovaAdbPhase.PAIRING_IN_PROGRESS
        AlertDialog(
            onDismissRequest = { if (!isSubmitting) showPairingCodeDialog = false },
            containerColor = LvngCarbon,
            title = {
                Text(
                    text = "Masukkan Kode Pairing",
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (novaAdbStatus.isPairingServiceFound && !novaAdbStatus.pairingHost.isNullOrBlank()) {
                            "Layanan ditemukan di ${novaAdbStatus.pairingHost}:${novaAdbStatus.pairingPort}. Ketik 6 digit kode Wireless Debugging:"
                        } else {
                            "Buka Opsi Developer > Wireless Debugging > Pasangkan perangkat dengan kode pairing, lalu ketik 6 digit kodenya di sini:"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LvngTextSecondary
                    )
                    OutlinedTextField(
                        value = pairingCodeInput,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(6)
                            pairingCodeInput = filtered
                        },
                        label = { Text("6 Digit Kode Pairing") },
                        singleLine = true,
                        enabled = !isSubmitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LvngCrimson,
                            unfocusedBorderColor = LvngBorderSubtle,
                            focusedTextColor = LvngTextPrimary,
                            unfocusedTextColor = LvngTextPrimary,
                            focusedLabelColor = LvngCrimson,
                            unfocusedLabelColor = LvngTextSecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("nova_pairing_code_input")
                    )
                    if (!novaAdbStatus.lastError.isNullOrBlank()) {
                        Text(
                            text = novaAdbStatus.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngCrimson
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSubmitNovaPairingCode(pairingCodeInput) },
                    enabled = !isSubmitting && pairingCodeInput.length == 6,
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    modifier = Modifier.testTag("nova_pairing_code_submit")
                ) {
                    Text(
                        text = if (isSubmitting) "Memproses..." else "Pair",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPairingCodeDialog = false },
                    enabled = !isSubmitting
                ) {
                    Text("Batal", color = LvngTextSecondary)
                }
            }
        )
    }

    if (showShizukuInstructionsDialog) {
        AlertDialog(
            onDismissRequest = { showShizukuInstructionsDialog = false },
            containerColor = LvngCarbon,
            title = {
                Text(
                    text = if (isId) "Cara Aktifin Shizuku" else "How to Start Shizuku",
                    color = LvngTextPrimary
                )
            },
            text = {
                Text(
                    text = if (isId) {
                        "1. Nyalain Opsi Developer > Wireless Debugging.\n2. Buka Shizuku lalu pairing & start.\n3. Balik ke Nova Touch lalu pencet Izinkan Shizuku."
                    } else {
                        "1. Enable Developer Options > Wireless Debugging.\n2. Open Shizuku to pair & start.\n3. Return here and tap Allow."
                    },
                    color = LvngTextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = { showShizukuInstructionsDialog = false }) {
                    Text("OK", color = LvngCrimson)
                }
            }
        )
    }

    if (showNovaInstructionsDialog) {
        AlertDialog(
            onDismissRequest = { showNovaInstructionsDialog = false },
            containerColor = LvngCarbon,
            title = {
                Text(
                    text = if (isId) "Cara Pasang Via Nova Touch" else "Via Nova Touch Setup",
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (isId) {
                        "1. Ketuk Mulai Pairing di kartu Via Nova Touch.\n" +
                            "2. Ketuk Opsi Developer lalu nyalakan Wireless Debugging (Android 11–16).\n" +
                            "3. Ketuk 'Pasangkan perangkat dengan kode pairing'.\n" +
                            "4. Saat notifikasi 'Layanan pairing ditemukan' muncul, ketuk 'Masukkan kode pairing'.\n" +
                            "5. Masukkan 6 digit kode tersebut — Nova Touch otomatis terhubung ke ADB & mengaktifkan layanan kontrol."
                    } else {
                        "1. Tap Start Pairing on the Via Nova Touch card.\n" +
                            "2. Open Developer Options and enable Wireless Debugging.\n" +
                            "3. Tap 'Pair device with pairing code'.\n" +
                            "4. Tap 'Masukkan kode pairing' on the notification and enter the 6-digit PIN."
                    },
                    color = LvngTextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = { showNovaInstructionsDialog = false }) {
                    Text("Mengerti", color = LvngCrimson)
                }
            }
        )
    }

    if (showShizukuMissingDialog) {
        AlertDialog(
            onDismissRequest = { showShizukuMissingDialog = false },
            containerColor = LvngCarbon,
            title = {
                Text("Shizuku", color = LvngTextPrimary)
            },
            text = {
                Text(
                    text = if (isId) {
                        "Shizuku belum kepasang di HP ini. Kamu bisa install Shizuku atau pakai aktivasi Via Nova Touch di bawah."
                    } else {
                        "Shizuku is not installed. You can install Shizuku or use Via Nova Touch below."
                    },
                    color = LvngTextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = { showShizukuMissingDialog = false }) {
                    Text("OK", color = LvngCrimson)
                }
            }
        )
    }
}

@Composable
private fun NovaAdbStatusRow(
    label: String,
    value: String,
    isPositive: Boolean,
    tag: String
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LvngTextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (isPositive) LvngEmerald else LvngTextSecondary,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun KeyMappingManagerScreen(
    addedGames: List<GameProfile>,
    language: AppLanguage,
    onExportJson: suspend () -> String,
    onImportJson: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isId = language == AppLanguage.ID

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = onExportJson()
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray())
                    }
                }
            }
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { text ->
                onImportJson(text)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LvngVoid)
            .statusBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("mapping_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Kembali",
                    tint = LvngTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (isId) "Atur Keymap" else "Manage Mapping",
                style = MaterialTheme.typography.titleLarge,
                color = LvngTextPrimary,
                fontWeight = FontWeight.Bold
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Text(
                text = if (isId) {
                    "Backup / share keymap"
                } else {
                    "Back up / share keymaps"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = LvngCrimson
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (addedGames.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(18.dp))
                        .padding(horizontal = 24.dp, vertical = 28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.SportsEsports,
                        contentDescription = null,
                        tint = LvngCrimson,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (isId) "Belum ada game" else "No games yet",
                        style = MaterialTheme.typography.titleLarge,
                        color = LvngTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isId) {
                            "Tambah game dulu baru atur keymap"
                        } else {
                            "Add a game first to edit its keymap"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LvngTextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { createDocLauncher.launch("nova_touch_mappings.json") },
                        colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export JSON", style = MaterialTheme.typography.labelLarge)
                    }

                    OutlinedButton(
                        onClick = { openDocLauncher.launch(arrayOf("application/json", "*/*")) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, tint = LvngTextPrimary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import JSON", style = MaterialTheme.typography.labelLarge, color = LvngTextPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(addedGames, key = { it.packageName }) { game ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(LvngCarbon)
                                .border(1.dp, LvngBorderSubtle, RoundedCornerShape(14.dp))
                                .padding(14.dp)
                        ) {
                            Column {
                                Text(
                                    text = game.appName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LvngTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${game.keymapNodes.size} tombol kesimpen",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LvngTextSecondary
                                )
                            }
                            Text(
                                text = game.performanceMode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = LvngCrimson,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
