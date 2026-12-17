package com.example

import com.example.data.AccountRepository
import com.example.data.DeviceIdentity
import com.example.data.DeviceIdentityMatcher
import com.example.model.AccountRole
import com.example.model.GAME_LAUNCH_TOKEN_COST
import com.example.model.LicenseAccount
import com.example.model.LvngSpaceUiState
import com.example.model.TokenRequestItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenAndAccountTest {

    @Test
    fun gameLaunchTokenCost_isFiveTokens() {
        assertEquals(5, GAME_LAUNCH_TOKEN_COST)
    }

    @Test
    fun defaultLicenseAccount_startsWithZeroTokens() {
        val account = LicenseAccount(id = "user1", userId = "123456", username = "User1")
        assertEquals(0, account.tokens)
        assertEquals("123456", account.userId)
        assertEquals(AccountRole.REGULAR, account.accountRole)
        assertFalse(account.isExpiredNow())
    }

    @Test
    fun uiState_exposesLoggedInUserIdAndTokens() {
        val state = LvngSpaceUiState(
            loggedInAccountId = "tester",
            loggedInUserId = "654321",
            loggedInUsername = "Tester",
            loggedInTokens = 15
        )
        assertEquals("654321", state.loggedInUserId)
        assertEquals(15, state.loggedInTokens)
    }

    @Test
    fun uniqueUserIdGenerator_producesSixDigitNonCollidingId() {
        val used = setOf("100001", "100002", "999999")
        val generated = AccountRepository.generateUniqueUserId(used)
        assertEquals(6, generated.length)
        assertTrue(generated.all { it.isDigit() })
        assertTrue(generated.toInt() in 100_000..999_999)
        assertTrue(generated !in used)
    }

    @Test
    fun sha256Hex_hashesConsistently() {
        val h1 = AccountRepository.sha256Hex("secret123")
        val h2 = AccountRepository.sha256Hex("secret123")
        val h3 = AccountRepository.sha256Hex("other123")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }

    @Test
    fun ownerCodeConstant_matches100214() {
        assertEquals("100214", AccountRepository.OWNER_CODE)
    }

    @Test
    fun deviceIdentityMatcher_matchesPrimaryAndLegacyIds() {
        val legacy = "abcd1234-0123456789abcdef"
        val id = DeviceIdentity(primaryDeviceId = "dev_abc123", legacyCachedDeviceId = legacy)
        assertTrue(DeviceIdentityMatcher.isSameDevice("dev_abc123", id))
        assertTrue(DeviceIdentityMatcher.isSameDevice(legacy, id))
        assertFalse(DeviceIdentityMatcher.isSameDevice("other_dev", id))
    }

    @Test
    fun tokenRequestItem_storesRequesterMetadata() {
        val req = TokenRequestItem(
            id = "req_01",
            accountId = "alpha",
            userId = "482910",
            username = "Alpha",
            requestedTokens = 50,
            createdAtMillis = 5000L
        )
        assertEquals("482910", req.userId)
        assertEquals(50, req.requestedTokens)
    }
}
