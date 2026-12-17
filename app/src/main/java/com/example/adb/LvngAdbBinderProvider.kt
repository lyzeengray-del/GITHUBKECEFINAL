package com.example.adb

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import com.example.shizuku.LvngShizukuManager
import kotlinx.coroutines.CompletableDeferred
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Nonce-authenticated IPC ContentProvider bridge receiving the live [IBinder]
 * instantiated inside `uid 2000` (shell) by [LvngAdbBootstrap].
 */
class LvngAdbBinderProvider : ContentProvider() {

    companion object {
        const val METHOD_SUBMIT_BINDER = "nova_adb_submit_binder"
        const val EXTRA_BINDER = "binder"
        const val EXTRA_NONCE = "nonce"

        @Volatile
        private var expectedNonce: String? = null

        @Volatile
        private var pendingBinderWaiter: CompletableDeferred<IBinder>? = null

        fun authorityFor(packageName: String): String = "$packageName.adb_bridge"

        fun prepareLaunchNonce(): Pair<String, CompletableDeferred<IBinder>> {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            val nonce = bytes.joinToString("") { "%02x".format(it) }
            val deferred = CompletableDeferred<IBinder>()
            expectedNonce = nonce
            pendingBinderWaiter = deferred
            return nonce to deferred
        }

        fun clearPendingLaunch() {
            pendingBinderWaiter?.cancel()
            pendingBinderWaiter = null
            expectedNonce = null
        }
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_SUBMIT_BINDER) {
            return super.call(method, arg, extras)
        }
        val callingUid = Binder.getCallingUid()
        if (callingUid != 2000 && callingUid != 0 && callingUid != Process.myUid()) {
            throw SecurityException("UID tidak berwenang ($callingUid)")
        }

        val activeNonce = expectedNonce
        val submittedNonce = arg ?: extras?.getString(EXTRA_NONCE)
        if (activeNonce.isNullOrBlank() || submittedNonce.isNullOrBlank()) {
            throw SecurityException("Sesi handshake ADB belum diinisialisasi")
        }
        if (!MessageDigest.isEqual(
                activeNonce.toByteArray(Charsets.UTF_8),
                submittedNonce.toByteArray(Charsets.UTF_8)
            )
        ) {
            throw SecurityException("Nonce handshake ADB tidak cocok")
        }

        val binder = extras?.getBinder(EXTRA_BINDER)
            ?: throw IllegalArgumentException("Binder input service tidak ditemukan di Bundle")

        LvngShizukuManager.setAdbInputBinder(binder)
        pendingBinderWaiter?.complete(binder)
        expectedNonce = null
        return Bundle().apply {
            putBoolean("ok", true)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
