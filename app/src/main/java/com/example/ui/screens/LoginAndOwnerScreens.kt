package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Toll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccountDurationOption
import com.example.model.AccountRole
import com.example.model.LicenseAccount
import com.example.model.TokenRequestItem
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCarbon
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonDark
import com.example.ui.theme.LvngCrimsonSoft
import com.example.ui.theme.LvngCyan
import com.example.ui.theme.LvngElevated
import com.example.ui.theme.LvngEmerald
import com.example.ui.theme.LvngObsidian
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import com.example.ui.theme.LvngVoid
import com.example.viewmodel.AccountsUiState
import com.example.viewmodel.LoginFormUiState

@Composable
fun LoginScreen(
    formState: LoginFormUiState,
    onLoginSubmit: (username: String, password: String) -> Unit,
    onVerifyOwnerCode: (code: String) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    var showOwnerCodeDialog by remember { mutableStateOf(false) }
    var ownerCodeInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF1E0A33),
                        LvngVoid,
                        LvngVoid
                    )
                )
            )
            .statusBarsPadding()
            .imePadding()
    ) {
        // Top Header: Branding on Left, Owner Profile Button on Top-Right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(id = R.drawable.lvng_space_logo),
                    contentDescription = "Nova Touch",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Nova Touch",
                        style = MaterialTheme.typography.titleMedium,
                        color = LvngTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "LOGIN PANEL",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngCrimson
                    )
                }
            }

            // Owner Profile Icon Button (Top-Right)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(LvngCarbon)
                    .border(1.dp, LvngCrimson.copy(alpha = 0.55f), CircleShape)
                    .clickable {
                        onClearError()
                        ownerCodeInput = ""
                        showOwnerCodeDialog = true
                    }
                    .testTag("owner_profile_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.AccountCircle,
                    contentDescription = "Panel Owner",
                    tint = LvngCrimson,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Main Centered Login Form Card
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(LvngCarbon)
                    .border(1.dp, LvngBorderSubtle, RoundedCornerShape(24.dp))
                    .padding(24.dp)
            ) {
                Text(
                    text = "Login Akun",
                    style = MaterialTheme.typography.headlineSmall,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Masukin username & password dari owner",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LvngTextSecondary
                )

                Spacer(modifier = Modifier.height(18.dp))

                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        onClearError()
                    },
                    label = { Text("Username") },
                    leadingIcon = {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = LvngCrimson)
                    },
                    singleLine = true,
                    colors = lvngTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("login_username_input")
                )

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        onClearError()
                    },
                    label = { Text("Password") },
                    leadingIcon = {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = LvngCrimson)
                    },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "Sembunyikan Password" else "Lihat Password",
                                tint = LvngTextSecondary
                            )
                        }
                    },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    colors = lvngTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("login_password_input")
                )

                if (!formState.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(LvngCrimson.copy(alpha = 0.14f))
                            .border(1.dp, LvngCrimson.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = formState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngCrimsonSoft
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = { onLoginSubmit(username, password) },
                    enabled = !formState.isLoading,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("login_submit_button")
                ) {
                    if (formState.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            text = "MASUK",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "1 akun cuma buat 1 HP ya",
                    style = MaterialTheme.typography.labelSmall,
                    color = LvngTextSecondary
                )
            }
        }
    }

    if (showOwnerCodeDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!formState.ownerAuthLoading) {
                    showOwnerCodeDialog = false
                }
            },
            containerColor = LvngCarbon,
            titleContentColor = LvngTextPrimary,
            textContentColor = LvngTextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Filled.AdminPanelSettings,
                    contentDescription = null,
                    tint = LvngCrimson,
                    modifier = Modifier.size(30.dp)
                )
            },
            title = {
                Text(
                    text = "Panel Owner",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = "Masukin kode owner buat kelola akun & token",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LvngTextSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedTextField(
                        value = ownerCodeInput,
                        onValueChange = {
                            ownerCodeInput = it
                            onClearError()
                        },
                        label = { Text("Kode Owner") },
                        leadingIcon = {
                            Icon(Icons.Filled.Key, contentDescription = null, tint = LvngCrimson)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("owner_code_input")
                    )

                    if (!formState.ownerAuthError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = formState.ownerAuthError,
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngCrimsonSoft
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onVerifyOwnerCode(ownerCodeInput) },
                    enabled = !formState.ownerAuthLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    modifier = Modifier.testTag("owner_code_submit")
                ) {
                    if (formState.ownerAuthLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Masuk Owner", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showOwnerCodeDialog = false },
                    enabled = !formState.ownerAuthLoading
                ) {
                    Text("Batal", color = LvngTextSecondary)
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OwnerPanelScreen(
    formState: LoginFormUiState,
    accountsState: AccountsUiState,
    tokenRequests: List<TokenRequestItem>,
    onCreateAccount: (username: String, password: String, duration: AccountDurationOption, customDays: String, role: AccountRole, onSuccess: () -> Unit) -> Unit,
    onDeleteAccount: (accountId: String, username: String) -> Unit,
    onAcceptTokenRequest: (requestId: String) -> Unit,
    onDenyTokenRequest: (requestId: String) -> Unit,
    onAddTokensById: (targetUserId: String, amountRaw: String, onAdded: () -> Unit) -> Unit,
    onResetTokensById: (targetUserId: String, onReset: () -> Unit) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var newUsername by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var selectedDuration by remember { mutableStateOf(AccountDurationOption.LIFETIME) }
    var selectedRole by remember { mutableStateOf(AccountRole.REGULAR) }
    var customDaysInput by remember { mutableStateOf("14") }

    var showAddTokenByIdDialog by remember { mutableStateOf(false) }
    var targetIdInput by remember { mutableStateOf("") }
    var addTokenAmountInput by remember { mutableStateOf("") }

    var showResetTokenDialog by remember { mutableStateOf(false) }
    var resetTargetIdInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LvngVoid)
            .statusBarsPadding()
            .imePadding()
    ) {
        // Header Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("owner_panel_back")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Kembali",
                    tint = LvngTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Panel Owner",
                    style = MaterialTheme.typography.titleLarge,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Kelola akun, request & token user",
                    style = MaterialTheme.typography.bodySmall,
                    color = LvngTextSecondary
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Feedback strip if any owner action occurred
            if (!formState.ownerActionFeedback.isNullOrBlank()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(LvngCrimson.copy(alpha = 0.14f))
                            .border(1.dp, LvngCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = formState.ownerActionFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // 1. TAMBAH TOKEN & TAMBAH TOKEN V ID Section
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(20.dp))
                        .padding(18.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "TAMBAH TOKEN",
                            style = MaterialTheme.typography.titleMedium,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Request token masuk dari pengguna",
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngTextSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    targetIdInput = ""
                                    addTokenAmountInput = ""
                                    showAddTokenByIdDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("owner_add_token_by_id_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AddCircleOutline,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "TAMBAH TOKEN V ID",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    resetTargetIdInput = ""
                                    showResetTokenDialog = true
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = LvngObsidian,
                                    contentColor = LvngCrimsonSoft
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, LvngCrimson.copy(alpha = 0.65f)),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("owner_reset_token_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.RestartAlt,
                                    contentDescription = null,
                                    tint = LvngCrimsonSoft,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "RESET TOKEN",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LvngCrimsonSoft,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (tokenRequests.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(LvngObsidian)
                                .border(1.dp, LvngBorderSubtle, RoundedCornerShape(14.dp))
                                .padding(18.dp)
                        ) {
                            Text(
                                text = "Belum ada request token masuk",
                                style = MaterialTheme.typography.bodySmall,
                                color = LvngTextSecondary
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            tokenRequests.forEach { req ->
                                TokenRequestCard(
                                    request = req,
                                    enabled = !formState.ownerActionLoading,
                                    onAccept = { onAcceptTokenRequest(req.id) },
                                    onDeny = { onDenyTokenRequest(req.id) }
                                )
                            }
                        }
                    }
                }
            }

            // 2. Form Buat Akun Baru
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(20.dp))
                        .padding(18.dp)
                ) {
                    Text(
                        text = "Tambah Akun Baru",
                        style = MaterialTheme.typography.titleMedium,
                        color = LvngTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = newUsername,
                        onValueChange = { newUsername = it },
                        label = { Text("Username Baru") },
                        placeholder = { Text("contoh: player_01") },
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("owner_create_username")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text("Password Baru") },
                        placeholder = { Text("Minimal 3 karakter") },
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("owner_create_password")
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Durasi Aktif Akun",
                        style = MaterialTheme.typography.labelLarge,
                        color = LvngTextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AccountDurationOption.entries.forEach { option ->
                            val selected = selectedDuration == option
                            FilterChip(
                                selected = selected,
                                onClick = { selectedDuration = option },
                                label = {
                                    Text(
                                        text = option.labelId,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = LvngCrimson,
                                    selectedLabelColor = Color.White,
                                    containerColor = LvngObsidian,
                                    labelColor = LvngTextSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = LvngBorderSubtle,
                                    selectedBorderColor = LvngCrimson
                                ),
                                modifier = Modifier.testTag("duration_chip_${option.id}")
                            )
                        }
                    }

                    if (selectedDuration == AccountDurationOption.CUSTOM) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customDaysInput,
                            onValueChange = { raw ->
                                if (raw.all { it.isDigit() } && raw.length <= 4) {
                                    customDaysInput = raw
                                }
                            },
                            label = { Text("Jumlah Hari (Custom)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = lvngTextFieldColors(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("owner_custom_days_input")
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Role Akun",
                        style = MaterialTheme.typography.labelLarge,
                        color = LvngTextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AccountRole.entries.forEach { roleOption ->
                            val selected = selectedRole == roleOption
                            FilterChip(
                                selected = selected,
                                onClick = { selectedRole = roleOption },
                                label = {
                                    Text(
                                        text = roleOption.labelId,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = LvngCrimson,
                                    selectedLabelColor = Color.White,
                                    containerColor = LvngObsidian,
                                    labelColor = LvngTextSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = LvngBorderSubtle,
                                    selectedBorderColor = LvngCrimson
                                ),
                                modifier = Modifier.testTag("role_chip_${roleOption.id}")
                            )
                        }
                    }

                    Text(
                        text = if (selectedRole == AccountRole.OWNER) {
                            "Akses khusus: dapet fitur Sensivitas (Pelicin) di menu Mapping."
                        } else {
                            "Akses standar: fitur Keymapping & Macro saja (Sensivitas disembunyikan)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selectedRole == AccountRole.OWNER) LvngCrimsonSoft else LvngTextSecondary
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            onCreateAccount(newUsername, newPassword, selectedDuration, customDaysInput, selectedRole) {
                                newUsername = ""
                                newPassword = ""
                            }
                        },
                        enabled = !formState.ownerActionLoading,
                        colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("owner_create_submit")
                    ) {
                        if (formState.ownerActionLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                text = "Buat Akun Sekarang",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 3. Daftar Akun Terdaftar
            item {
                Text(
                    text = "DAFTAR AKUN TERDAFTAR",
                    style = MaterialTheme.typography.labelLarge,
                    color = LvngTextSecondary,
                    fontWeight = FontWeight.Bold
                )
            }

            when (accountsState) {
                is AccountsUiState.Loading -> {
                    item {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp)
                        ) {
                            CircularProgressIndicator(color = LvngCrimson)
                        }
                    }
                }

                is AccountsUiState.Error -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(LvngCarbon)
                                .border(1.dp, LvngCrimson.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .padding(16.dp)
                        ) {
                            Text(
                                text = accountsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = LvngCrimsonSoft
                            )
                        }
                    }
                }

                is AccountsUiState.Success -> {
                    if (accountsState.accounts.isEmpty()) {
                        item {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(LvngCarbon)
                                    .border(1.dp, LvngBorderSubtle, RoundedCornerShape(16.dp))
                                    .padding(24.dp)
                            ) {
                                Text(
                                    text = "Belum ada akun, bikin dulu di atas",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LvngTextSecondary
                                )
                            }
                        }
                    } else {
                        items(accountsState.accounts, key = { it.id }) { account ->
                            OwnerAccountCard(
                                account = account,
                                onDelete = { onDeleteAccount(account.id, account.username) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddTokenByIdDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!formState.ownerActionLoading) {
                    showAddTokenByIdDialog = false
                }
            },
            containerColor = LvngCarbon,
            titleContentColor = LvngTextPrimary,
            textContentColor = LvngTextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Filled.Toll,
                    contentDescription = null,
                    tint = LvngCrimson,
                    modifier = Modifier.size(30.dp)
                )
            },
            title = {
                Text(
                    text = "TAMBAH TOKEN V ID",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = targetIdInput,
                        onValueChange = { raw ->
                            targetIdInput = raw.filter { it.isLetterOrDigit() }.take(16)
                        },
                        label = { Text("MASUKKAN ID") },
                        placeholder = { Text("Contoh: 482910") },
                        leadingIcon = {
                            Icon(Icons.Filled.Badge, contentDescription = null, tint = LvngCrimson)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_token_target_id_input")
                    )

                    OutlinedTextField(
                        value = addTokenAmountInput,
                        onValueChange = { raw ->
                            addTokenAmountInput = raw.filter { it.isDigit() }.take(6)
                        },
                        label = { Text("JUMLAH TOKEN") },
                        placeholder = { Text("Contoh: 50") },
                        leadingIcon = {
                            Icon(Icons.Filled.Toll, contentDescription = null, tint = LvngCrimson)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_token_amount_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddTokensById(targetIdInput, addTokenAmountInput) {
                            showAddTokenByIdDialog = false
                        }
                    },
                    enabled = !formState.ownerActionLoading &&
                        targetIdInput.isNotBlank() &&
                        addTokenAmountInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    modifier = Modifier.testTag("add_token_by_id_submit")
                ) {
                    Text("TAMBAH TOKEN", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddTokenByIdDialog = false },
                    enabled = !formState.ownerActionLoading
                ) {
                    Text("Batal", color = LvngTextSecondary)
                }
            },
            modifier = Modifier.testTag("add_token_by_id_dialog")
        )
    }

    if (showResetTokenDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!formState.ownerActionLoading) {
                    showResetTokenDialog = false
                }
            },
            containerColor = LvngCarbon,
            titleContentColor = LvngTextPrimary,
            textContentColor = LvngTextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Filled.RestartAlt,
                    contentDescription = null,
                    tint = LvngCrimson,
                    modifier = Modifier.size(30.dp)
                )
            },
            title = {
                Text(
                    text = "RESET TOKEN",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Masukkan ID user untuk mereset token menjadi 0.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LvngTextSecondary
                    )
                    OutlinedTextField(
                        value = resetTargetIdInput,
                        onValueChange = { raw ->
                            resetTargetIdInput = raw.filter { it.isLetterOrDigit() }.take(16)
                        },
                        label = { Text("MASUKKAN ID") },
                        placeholder = { Text("Contoh: 482910") },
                        leadingIcon = {
                            Icon(Icons.Filled.Badge, contentDescription = null, tint = LvngCrimson)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = lvngTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reset_token_target_id_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onResetTokensById(resetTargetIdInput) {
                            showResetTokenDialog = false
                        }
                    },
                    enabled = !formState.ownerActionLoading && resetTargetIdInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    modifier = Modifier.testTag("reset_token_confirm_button")
                ) {
                    Text("CONFIRM", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetTokenDialog = false },
                    enabled = !formState.ownerActionLoading
                ) {
                    Text("Batal", color = LvngTextSecondary)
                }
            },
            modifier = Modifier.testTag("reset_token_dialog")
        )
    }
}

@Composable
private fun TokenRequestCard(
    request: TokenRequestItem,
    enabled: Boolean,
    onAccept: () -> Unit,
    onDeny: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LvngObsidian)
            .border(1.dp, LvngBorderSubtle, RoundedCornerShape(14.dp))
            .padding(14.dp)
            .testTag("token_request_card_${request.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = request.username,
                    style = MaterialTheme.typography.titleSmall,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "ID: ${request.userId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LvngCyan
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(LvngCrimson.copy(alpha = 0.18f))
                    .border(1.dp, LvngCrimson.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "+${request.requestedTokens} Token",
                    style = MaterialTheme.typography.labelMedium,
                    color = LvngCrimsonSoft,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onAccept,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("accept_token_request_${request.id}")
            ) {
                Text("ACCEPT", color = Color.White, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = onDeny,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, LvngBorderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = LvngElevated,
                    contentColor = LvngCrimsonSoft
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("deny_token_request_${request.id}")
            ) {
                Text("DENIED", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun OwnerAccountCard(
    account: LicenseAccount,
    onDelete: () -> Unit
) {
    val isExpired = account.isExpiredNow()
    val durationLabel = when {
        account.isLifetimeAccount -> "LIFETIME"
        isExpired -> "KEDALUWARSA"
        else -> {
            val remainingMs = (account.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
            val remainingHours = remainingMs / 3_600_000L
            val days = remainingHours / 24L
            val hours = remainingHours % 24L
            if (days > 0) "${account.durationDays} Hari • Sisa ${days}h ${hours}j"
            else "${account.durationDays} Hari • Sisa ${hours}j"
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(LvngCarbon)
            .border(1.dp, LvngBorderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("owner_account_card_${account.id}")
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = account.username,
                    style = MaterialTheme.typography.titleMedium,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                val isOwnerAcc = account.accountRole == AccountRole.OWNER
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isOwnerAcc) LvngCrimson.copy(alpha = 0.22f) else LvngElevated
                        )
                        .border(
                            width = 1.dp,
                            color = if (isOwnerAcc) LvngCrimson.copy(alpha = 0.7f) else LvngBorderSubtle,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = account.accountRole.labelId.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isOwnerAcc) LvngCrimsonSoft else LvngTextSecondary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                isExpired -> LvngCrimsonDark.copy(alpha = 0.6f)
                                account.isLifetimeAccount -> LvngEmerald.copy(alpha = 0.16f)
                                else -> LvngElevated
                            }
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = durationLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isExpired -> LvngCrimsonSoft
                            account.isLifetimeAccount -> LvngEmerald
                            else -> LvngAmber
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(LvngObsidian)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "ID: ${account.userId.ifBlank { "-" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(LvngCrimson.copy(alpha = 0.16f))
                        .border(1.dp, LvngCrimson.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${account.tokens} Token",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngCrimsonSoft,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (account.hasDeviceLock) Icons.Filled.PhoneAndroid else Icons.Filled.Schedule,
                    contentDescription = null,
                    tint = if (account.hasDeviceLock) LvngCrimson else LvngCyan,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (account.hasDeviceLock) {
                        "Terkunci di ${account.boundDeviceName.ifBlank { "1 HP" }}"
                    } else {
                        "Belum dipakai (tersedia 1 HP)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (account.hasDeviceLock) LvngTextPrimary else LvngCyan
                )
            }
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier
                .size(48.dp)
                .testTag("owner_delete_${account.id}")
        ) {
            Icon(
                imageVector = Icons.Filled.DeleteOutline,
                contentDescription = "Hapus Akun ${account.username}",
                tint = LvngCrimson
            )
        }
    }
}

@Composable
private fun lvngTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LvngCrimson,
    unfocusedBorderColor = LvngBorderSubtle,
    focusedContainerColor = LvngObsidian,
    unfocusedContainerColor = LvngObsidian,
    focusedTextColor = LvngTextPrimary,
    unfocusedTextColor = LvngTextPrimary,
    focusedLabelColor = LvngCrimson,
    unfocusedLabelColor = LvngTextSecondary
)
