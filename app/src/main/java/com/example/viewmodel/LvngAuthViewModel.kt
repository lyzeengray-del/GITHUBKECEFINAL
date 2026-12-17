package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountRepository
import com.example.data.LvngPreferencesRepository
import com.example.model.AccountDurationOption
import com.example.model.AccountRole
import com.example.model.LicenseAccount
import com.example.model.TokenRequestItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AccountsUiState {
    data object Loading : AccountsUiState
    data class Success(val accounts: List<LicenseAccount>) : AccountsUiState
    data class Error(val message: String) : AccountsUiState
}

data class LoginFormUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val isOwnerPanelOpen: Boolean = false,
    val ownerAuthLoading: Boolean = false,
    val ownerAuthError: String? = null,
    val ownerActionLoading: Boolean = false,
    val ownerActionFeedback: String? = null
)

class LvngAuthViewModel(
    private val accountRepository: AccountRepository,
    private val prefsRepository: LvngPreferencesRepository
) : ViewModel() {

    private val _formState = MutableStateFlow(LoginFormUiState())
    val formState: StateFlow<LoginFormUiState> = _formState.asStateFlow()

    private val _isOwnerOpen = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val ownerAccountsState: StateFlow<AccountsUiState> = _isOwnerOpen
        .flatMapLatest { open ->
            if (!open) {
                flowOf<AccountsUiState>(AccountsUiState.Loading)
            } else {
                accountRepository.observeAccounts()
                    .map<List<LicenseAccount>, AccountsUiState> { AccountsUiState.Success(it) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "Error observing accounts", error)
                        emit(AccountsUiState.Error(error.localizedMessage ?: "Gagal memuat daftar akun"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = AccountsUiState.Loading
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val tokenRequestsState: StateFlow<List<TokenRequestItem>> = _isOwnerOpen
        .flatMapLatest { open ->
            if (!open) {
                flowOf(emptyList())
            } else {
                accountRepository.observeTokenRequests()
                    .catch { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "Error observing token requests", error)
                        emit(emptyList())
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    fun clearLoginError() {
        _formState.update { it.copy(errorMessage = null) }
    }

    fun clearOwnerErrors() {
        _formState.update { it.copy(ownerAuthError = null, ownerActionFeedback = null) }
    }

    fun closeOwnerPanel() {
        _isOwnerOpen.value = false
        _formState.update {
            it.copy(
                isOwnerPanelOpen = false,
                ownerAuthError = null,
                ownerActionFeedback = null
            )
        }
    }

    fun loginWithUsernamePassword(
        username: String,
        password: String,
        onLoginSuccess: () -> Unit
    ) {
        if (_formState.value.isLoading) return
        _formState.update { it.copy(isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            val deviceIdentity = prefsRepository.getDeviceIdentity()
            val result = accountRepository.loginAndBindDevice(
                usernameRaw = username,
                passwordRaw = password,
                deviceIdentity = deviceIdentity
            )
            result.fold(
                onSuccess = { account ->
                    prefsRepository.saveLoginSession(
                        accountId = account.id,
                        userId = account.userId,
                        username = account.username,
                        expiresAtMillis = account.expiresAtMillis,
                        role = account.accountRole
                    )
                    _formState.update { it.copy(isLoading = false, errorMessage = null) }
                    onLoginSuccess()
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.localizedMessage ?: "Login gagal"
                        )
                    }
                }
            )
        }
    }

    fun verifyOwnerCode(
        code: String,
        onVerified: () -> Unit
    ) {
        if (_formState.value.ownerAuthLoading) return
        _formState.update { it.copy(ownerAuthLoading = true, ownerAuthError = null) }

        val result = accountRepository.verifyOwnerCode(code)
        result.fold(
            onSuccess = {
                _isOwnerOpen.value = true
                _formState.update {
                    it.copy(
                        ownerAuthLoading = false,
                        isOwnerPanelOpen = true,
                        ownerAuthError = null
                    )
                }
                onVerified()
            },
            onFailure = { error ->
                _formState.update {
                    it.copy(
                        ownerAuthLoading = false,
                        ownerAuthError = error.localizedMessage ?: "Kode Owner tidak valid"
                    )
                }
            }
        )
    }

    fun createAccount(
        username: String,
        password: String,
        durationOption: AccountDurationOption,
        customDaysRaw: String,
        role: AccountRole = AccountRole.REGULAR,
        onCreated: () -> Unit
    ) {
        if (_formState.value.ownerActionLoading) return
        val customDays = if (durationOption == AccountDurationOption.CUSTOM) {
            customDaysRaw.trim().toIntOrNull() ?: 0
        } else {
            0
        }

        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.createAccount(
                usernameRaw = username,
                passwordRaw = password,
                durationOption = durationOption,
                customDays = customDays,
                role = role
            )
            result.fold(
                onSuccess = { created ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "Akun '${created.username}' (ID: ${created.userId}) berhasil dibuat"
                        )
                    }
                    onCreated()
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal membuat akun"
                        )
                    }
                }
            )
        }
    }

    fun deleteAccount(accountId: String, username: String) {
        if (_formState.value.ownerActionLoading) return
        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.deleteAccount(accountId)
            result.fold(
                onSuccess = {
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "Akun '$username' berhasil dihapus"
                        )
                    }
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal menghapus akun"
                        )
                    }
                }
            )
        }
    }

    fun acceptTokenRequest(requestId: String) {
        if (_formState.value.ownerActionLoading) return
        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.acceptTokenRequest(requestId)
            result.fold(
                onSuccess = { req ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "ACCEPT: +${req.requestedTokens} Token ditambahkan ke ${req.username} (ID: ${req.userId})"
                        )
                    }
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal menyetujui request token"
                        )
                    }
                }
            )
        }
    }

    fun denyTokenRequest(requestId: String) {
        if (_formState.value.ownerActionLoading) return
        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.denyTokenRequest(requestId)
            result.fold(
                onSuccess = { req ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "DENIED: Request ${req.requestedTokens} Token dari ${req.username} ditolak"
                        )
                    }
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal menolak request token"
                        )
                    }
                }
            )
        }
    }

    fun addTokensById(
        targetUserId: String,
        amountRaw: String,
        onAdded: () -> Unit
    ) {
        if (_formState.value.ownerActionLoading) return
        val amount = amountRaw.trim().toIntOrNull()
        if (amount == null || amount <= 0) {
            _formState.update {
                it.copy(ownerActionFeedback = "Masukkan jumlah token yang valid (angka > 0).")
            }
            return
        }
        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.addTokensByUserId(targetUserId, amount)
            result.fold(
                onSuccess = { updated ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "+$amount Token berhasil ditambah ke ${updated.username} (ID: ${updated.userId}) • Total: ${updated.tokens} Token"
                        )
                    }
                    onAdded()
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal menambah token"
                        )
                    }
                }
            )
        }
    }

    fun resetTokensById(
        targetUserId: String,
        onReset: () -> Unit
    ) {
        if (_formState.value.ownerActionLoading) return
        val cleanId = targetUserId.trim()
        if (cleanId.isBlank()) {
            _formState.update {
                it.copy(ownerActionFeedback = "Masukkan ID user terlebih dahulu.")
            }
            return
        }
        _formState.update { it.copy(ownerActionLoading = true, ownerActionFeedback = null) }
        viewModelScope.launch {
            val result = accountRepository.resetTokensByUserId(cleanId)
            result.fold(
                onSuccess = { updated ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = "Token ${updated.username} (ID: ${updated.userId}) direset menjadi 0 Token"
                        )
                    }
                    onReset()
                },
                onFailure = { error ->
                    _formState.update {
                        it.copy(
                            ownerActionLoading = false,
                            ownerActionFeedback = error.localizedMessage ?: "Gagal mereset token"
                        )
                    }
                }
            )
        }
    }

    fun verifySavedSession(
        accountId: String,
        onInvalidSession: (reason: String) -> Unit
    ) {
        viewModelScope.launch {
            val deviceIdentity = prefsRepository.getDeviceIdentity()
            val result = accountRepository.verifyActiveSession(accountId, deviceIdentity)
            result.onSuccess { account ->
                prefsRepository.saveLoginSession(
                    accountId = account.id,
                    userId = account.userId,
                    username = account.username,
                    expiresAtMillis = account.expiresAtMillis,
                    role = account.accountRole
                )
            }
            result.onFailure { err ->
                val msg = err.localizedMessage ?: "Sesi akun tidak valid"
                if (err is AccountRepository.AccountSessionDeniedException ||
                    msg.contains("dihapus", ignoreCase = true) ||
                    msg.contains("berakhir", ignoreCase = true) ||
                    msg.contains("terkunci", ignoreCase = true)
                ) {
                    prefsRepository.clearLoginSession()
                    _formState.update { it.copy(errorMessage = msg) }
                    onInvalidSession(msg)
                }
            }
        }
    }

    fun logoutLocalSession() {
        viewModelScope.launch {
            prefsRepository.clearLoginSession()
        }
    }

    private companion object {
        const val TAG = "LvngAuthVM"
    }
}
