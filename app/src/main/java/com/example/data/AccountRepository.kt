package com.example.data

import android.content.Context
import android.os.Build
import com.example.model.AccountDurationOption
import com.example.model.AccountRole
import com.example.model.GAME_LAUNCH_TOKEN_COST
import com.example.model.LicenseAccount
import com.example.model.TokenRequestItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random

class AccountRepository(private val prefsRepo: LvngPreferencesRepository) {

    private val mutex = Mutex()

    fun verifyOwnerCode(enteredCode: String): Result<Unit> {
        val cleanedCode = enteredCode.trim()
        return if (cleanedCode == OWNER_CODE) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalArgumentException("Kode owner salah."))
        }
    }

    fun observeAccounts(): Flow<List<LicenseAccount>> =
        prefsRepo.preferencesFlow.map { prefs ->
            prefs.accounts.sortedByDescending { it.createdAtMillis }
        }

    fun observeTokenRequests(): Flow<List<TokenRequestItem>> =
        prefsRepo.preferencesFlow.map { prefs ->
            prefs.tokenRequests.sortedByDescending { it.createdAtMillis }
        }

    suspend fun createAccount(
        usernameRaw: String,
        passwordRaw: String,
        durationOption: AccountDurationOption,
        customDays: Int,
        role: AccountRole = AccountRole.REGULAR
    ): Result<LicenseAccount> = mutex.withLock {
        return runCatching {
            val trimmedUser = usernameRaw.trim()
            val accountId = trimmedUser.lowercase()
            require(accountId.matches(ACCOUNT_ID_REGEX)) {
                "Username minimal 3 huruf/angka."
            }
            require(passwordRaw.length in 3..64) {
                "Password minimal 3 karakter."
            }

            val resolvedDays: Long
            val expiresAtMillis: Long
            if (durationOption == AccountDurationOption.LIFETIME) {
                resolvedDays = -1L
                expiresAtMillis = -1L
            } else {
                val d = if (durationOption == AccountDurationOption.CUSTOM) {
                    customDays.toLong()
                } else {
                    durationOption.days
                }
                require(d in 1L..3650L) {
                    "Isi hari antara 1 - 3650."
                }
                resolvedDays = d
                expiresAtMillis = System.currentTimeMillis() + d * MILLIS_PER_DAY
            }

            val existing = prefsRepo.readAccountsSnapshot()
            if (existing.any { it.id == accountId }) {
                throw IllegalStateException("Username '$trimmedUser' udah kepake.")
            }

            val now = System.currentTimeMillis()
            val newUserId = generateUniqueUserId(existing.map { it.userId }.toSet())
            val account = LicenseAccount(
                id = accountId,
                userId = newUserId,
                username = trimmedUser,
                passwordHash = sha256Hex(passwordRaw),
                durationType = durationOption.id,
                durationDays = resolvedDays,
                expiresAtMillis = expiresAtMillis,
                boundDeviceId = "",
                boundDeviceName = "",
                role = role.id,
                tokens = 0,
                createdAtMillis = now,
                updatedAtMillis = now
            )

            prefsRepo.saveAccounts(existing + account)
            account
        }
    }

    suspend fun deleteAccount(accountId: String): Result<Unit> = mutex.withLock {
        return runCatching {
            require(accountId.isNotBlank()) { "ID akun tidak valid." }
            val existing = prefsRepo.readAccountsSnapshot()
            prefsRepo.saveAccounts(existing.filterNot { it.id == accountId })
            val requests = prefsRepo.readTokenRequestsSnapshot()
            prefsRepo.saveTokenRequests(requests.filterNot { it.accountId == accountId })
        }
    }

    class AccountSessionDeniedException(message: String) : IllegalStateException(message)

    suspend fun loginAndBindDevice(
        usernameRaw: String,
        passwordRaw: String,
        deviceIdentity: DeviceIdentity
    ): Result<LicenseAccount> = mutex.withLock {
        return runCatching {
            val accountId = usernameRaw.trim().lowercase()
            require(accountId.matches(ACCOUNT_ID_REGEX)) {
                "Masukkan username yang valid (minimal 3 karakter)."
            }
            require(passwordRaw.isNotEmpty()) {
                "Password tidak boleh kosong."
            }
            require(deviceIdentity.primaryDeviceId.length in 6..128) {
                "ID perangkat tidak valid."
            }

            val passwordHash = sha256Hex(passwordRaw)
            val deviceModel = readableDeviceName()
            val accounts = prefsRepo.readAccountsSnapshot()
            val index = accounts.indexOfFirst { it.id == accountId }
            if (index < 0) {
                throw IllegalStateException("Akun '$usernameRaw' ga ketemu.")
            }

            val account = accounts[index]
            if (account.passwordHash != passwordHash) {
                throw IllegalStateException("Password salah.")
            }
            if (account.isExpiredNow()) {
                throw IllegalStateException("Akun udah habis masa aktifnya.")
            }

            val resolvedUserId = account.userId.ifBlank {
                generateUniqueUserId(accounts.map { it.userId }.toSet())
            }

            val updatedAccount = when {
                account.boundDeviceId.isBlank() -> account.copy(
                    userId = resolvedUserId,
                    boundDeviceId = deviceIdentity.primaryDeviceId,
                    boundDeviceName = deviceModel,
                    updatedAtMillis = System.currentTimeMillis()
                )

                DeviceIdentityMatcher.isSameDevice(account.boundDeviceId, deviceIdentity) -> {
                    if (account.userId != resolvedUserId) {
                        account.copy(userId = resolvedUserId)
                    } else {
                        account
                    }
                }

                else -> {
                    val lockedLabel = account.boundDeviceName.ifBlank { "HP lain" }
                    throw IllegalStateException(
                        "Akun udah terkunci di $lockedLabel. Cuma bisa masuk di HP yang sama."
                    )
                }
            }

            if (updatedAccount != account) {
                val mutable = accounts.toMutableList()
                mutable[index] = updatedAccount
                prefsRepo.saveAccounts(mutable)
            }
            updatedAccount
        }
    }

    suspend fun verifyActiveSession(
        accountId: String,
        deviceIdentity: DeviceIdentity
    ): Result<LicenseAccount> = mutex.withLock {
        return runCatching {
            val accounts = prefsRepo.readAccountsSnapshot()
            val index = accounts.indexOfFirst { it.id == accountId }
            if (index < 0) {
                throw AccountSessionDeniedException("Akun udah dihapus owner.")
            }
            val account = accounts[index]
            if (account.isExpiredNow()) {
                throw AccountSessionDeniedException("Masa aktif akun udah berakhir.")
            }
            if (account.boundDeviceId.isNotBlank() &&
                !DeviceIdentityMatcher.isSameDevice(account.boundDeviceId, deviceIdentity)
            ) {
                throw AccountSessionDeniedException("Akun terkunci di HP lain.")
            }
            if (account.userId.isBlank()) {
                val fixed = account.copy(
                    userId = generateUniqueUserId(accounts.map { it.userId }.toSet())
                )
                val mutable = accounts.toMutableList()
                mutable[index] = fixed
                prefsRepo.saveAccounts(mutable)
                fixed
            } else {
                account
            }
        }
    }

    suspend fun requestTokens(
        accountId: String,
        requestedTokens: Int
    ): Result<TokenRequestItem> = mutex.withLock {
        return runCatching {
            require(requestedTokens in 1..100_000) {
                "Masukkan jumlah token antara 1 - 100.000."
            }
            val accounts = prefsRepo.readAccountsSnapshot()
            val account = accounts.firstOrNull { it.id == accountId }
                ?: throw IllegalStateException("Akun tidak ditemukan.")
            val request = TokenRequestItem(
                id = "req_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                accountId = account.id,
                userId = account.userId,
                username = account.username,
                requestedTokens = requestedTokens,
                createdAtMillis = System.currentTimeMillis()
            )
            val currentRequests = prefsRepo.readTokenRequestsSnapshot()
            prefsRepo.saveTokenRequests(listOf(request) + currentRequests)
            request
        }
    }

    suspend fun acceptTokenRequest(requestId: String): Result<TokenRequestItem> = mutex.withLock {
        return runCatching {
            val requests = prefsRepo.readTokenRequestsSnapshot()
            val req = requests.firstOrNull { it.id == requestId }
                ?: throw IllegalStateException("Request token tidak ditemukan.")

            val accounts = prefsRepo.readAccountsSnapshot().toMutableList()
            val accIdx = accounts.indexOfFirst { it.id == req.accountId || (req.userId.isNotBlank() && it.userId == req.userId) }
            if (accIdx < 0) {
                prefsRepo.saveTokenRequests(requests.filterNot { it.id == requestId })
                throw IllegalStateException("Akun untuk request ini sudah dihapus.")
            }

            val target = accounts[accIdx]
            val updated = target.copy(
                tokens = (target.tokens + req.requestedTokens).coerceAtLeast(0),
                updatedAtMillis = System.currentTimeMillis()
            )
            accounts[accIdx] = updated
            prefsRepo.saveAccounts(accounts)
            prefsRepo.saveTokenRequests(requests.filterNot { it.id == requestId })
            req
        }
    }

    suspend fun denyTokenRequest(requestId: String): Result<TokenRequestItem> = mutex.withLock {
        return runCatching {
            val requests = prefsRepo.readTokenRequestsSnapshot()
            val req = requests.firstOrNull { it.id == requestId }
                ?: throw IllegalStateException("Request token tidak ditemukan.")
            prefsRepo.saveTokenRequests(requests.filterNot { it.id == requestId })
            req
        }
    }

    suspend fun addTokensByUserId(
        targetUserIdRaw: String,
        amount: Int
    ): Result<LicenseAccount> = mutex.withLock {
        return runCatching {
            val cleanId = targetUserIdRaw.trim()
            require(cleanId.isNotBlank()) { "Masukkan ID user terlebih dahulu." }
            require(amount in 1..100_000) { "Jumlah token harus antara 1 - 100.000." }

            val accounts = prefsRepo.readAccountsSnapshot().toMutableList()
            val accIdx = accounts.indexOfFirst { it.userId == cleanId }
            if (accIdx < 0) {
                throw IllegalStateException("ID '$cleanId' tidak ditemukan.")
            }

            val target = accounts[accIdx]
            val updated = target.copy(
                tokens = (target.tokens + amount).coerceAtLeast(0),
                updatedAtMillis = System.currentTimeMillis()
            )
            accounts[accIdx] = updated
            prefsRepo.saveAccounts(accounts)
            updated
        }
    }

    suspend fun resetTokensByUserId(
        targetUserIdRaw: String
    ): Result<LicenseAccount> = mutex.withLock {
        return runCatching {
            val cleanId = targetUserIdRaw.trim()
            require(cleanId.isNotBlank()) { "Masukkan ID user terlebih dahulu." }

            val accounts = prefsRepo.readAccountsSnapshot().toMutableList()
            val accIdx = accounts.indexOfFirst { it.userId == cleanId }
            if (accIdx < 0) {
                throw IllegalStateException("ID '$cleanId' tidak ditemukan.")
            }

            val target = accounts[accIdx]
            val updated = target.copy(
                tokens = 0,
                updatedAtMillis = System.currentTimeMillis()
            )
            accounts[accIdx] = updated
            prefsRepo.saveAccounts(accounts)
            updated
        }
    }

    suspend fun spendTokensForGameLaunch(
        accountId: String,
        cost: Int = GAME_LAUNCH_TOKEN_COST
    ): Result<Int> = mutex.withLock {
        return runCatching {
            val accounts = prefsRepo.readAccountsSnapshot().toMutableList()
            val accIdx = accounts.indexOfFirst { it.id == accountId }
            if (accIdx < 0) {
                throw IllegalStateException("Sesi akun tidak ditemukan.")
            }
            val target = accounts[accIdx]
            if (target.tokens < cost) {
                throw IllegalStateException("Token tidak cukup! Butuh $cost Token (sisa ${target.tokens} Token).")
            }
            val nextTokens = (target.tokens - cost).coerceAtLeast(0)
            accounts[accIdx] = target.copy(
                tokens = nextTokens,
                updatedAtMillis = System.currentTimeMillis()
            )
            prefsRepo.saveAccounts(accounts)
            nextTokens
        }
    }

    companion object {
        const val OWNER_CODE = "100214"
        private const val MILLIS_PER_DAY = 86_400_000L
        private val ACCOUNT_ID_REGEX = Regex("^[a-z0-9_\\-]{3,32}$")

        @Volatile
        private var instance: AccountRepository? = null

        fun getInstance(context: Context): AccountRepository =
            instance ?: synchronized(this) {
                instance ?: AccountRepository(LvngPreferencesRepository(context.applicationContext))
                    .also { instance = it }
            }

        fun generateUniqueUserId(existingIds: Set<String>): String {
            repeat(50) {
                val candidate = Random.nextInt(100_000, 999_999).toString()
                if (candidate !in existingIds) return candidate
            }
            return (100_000 + existingIds.size + 1).toString()
        }

        fun sha256Hex(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun readableDeviceName(): String {
            val mfg = Build.MANUFACTURER.orEmpty().trim()
            val model = Build.MODEL.orEmpty().trim()
            val raw = if (model.startsWith(mfg, ignoreCase = true)) model else "$mfg $model".trim()
            return raw.ifBlank { "Android Device" }.take(80)
        }
    }
}
