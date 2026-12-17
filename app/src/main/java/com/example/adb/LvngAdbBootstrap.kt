package com.example.adb

import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import com.example.shizuku.LvngShizukuInputService
import java.lang.reflect.Method

/**
 * Entrypoint spawned directly under `uid 2000` (shell) via `app_process` over Nova Touch's
 * standalone Wireless Debugging ADB connection (no Shizuku / no PC required).
 *
 * Instantiates [LvngShizukuInputService] in `uid 2000`, delivers its live [IBinder] to
 * [LvngAdbBinderProvider] via `IContentProvider.call`, and pumps [Looper.loop].
 */
@Keep
object LvngAdbBootstrap {
    private const val TAG = "LvngAdbBootstrap"

    @JvmStatic
    fun main(args: Array<String>) {
        unlockHiddenApis()
        runCatching {
            @Suppress("DEPRECATION")
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper()
            }
        }.onFailure {
            runCatching { Looper.prepareMainLooper() }
        }

        val nonce = args.getOrNull(0).orEmpty()
        val targetPkg = args.getOrNull(1).orEmpty().ifBlank { "com.lvngspace.fsz" }
        val authority = args.getOrNull(2).orEmpty().ifBlank { "$targetPkg.adb_bridge" }

        if (nonce.isBlank()) {
            System.err.println("LVNG_ADB_ERR:missing_nonce")
            System.err.flush()
            return
        }

        val inputService = LvngShizukuInputService()
        val delivered = deliverBinderToApp(authority, nonce, inputService)
        if (!delivered.first) {
            System.err.println("LVNG_ADB_ERR:${delivered.second}")
            System.err.flush()
            return
        }

        println("LVNG_ADB_READY:uid=${Process.myUid()}:pid=${Process.myPid()}")
        System.out.flush()

        runCatching { Looper.loop() }
    }

    private fun deliverBinderToApp(
        authority: String,
        nonce: String,
        serviceBinder: IBinder
    ): Pair<Boolean, String> {
        val extras = Bundle().apply {
            putBinder(LvngAdbBinderProvider.EXTRA_BINDER, serviceBinder)
            putString(LvngAdbBinderProvider.EXTRA_NONCE, nonce)
        }

        val token = Binder()
        var am: Any? = null
        var holder: Any? = null
        return try {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            val amBinder = getService.invoke(null, "activity") as? IBinder
                ?: return false to "ServiceManager.getService(activity)=null"
            val amStub = Class.forName("android.app.IActivityManager\$Stub")
            am = amStub.getMethod("asInterface", IBinder::class.java).invoke(null, amBinder)
                ?: return false to "IActivityManager=null"

            holder = acquireExternalProviderHolder(am, authority, token)
                ?: return false to "getContentProviderExternal($authority)=null"

            val provider = holder.javaClass.getField("provider").get(holder)
                ?: return false to "ContentProviderHolder.provider=null"

            val callErrors = mutableListOf<String>()
            val called = invokeContentProviderCall(provider, authority, nonce, extras, callErrors)
            if (!called) {
                return false to "IContentProvider.call gagal [${callErrors.joinToString("; ")}]"
            }
            true to "ok"
        } catch (t: Throwable) {
            val root = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            Log.e(TAG, "deliverBinderToApp failed", root)
            false to "${root.javaClass.simpleName}:${root.message}"
        } finally {
            if (am != null && holder != null) {
                releaseExternalProvider(am, authority, token)
            }
        }
    }

    private fun acquireExternalProviderHolder(am: Any, authority: String, token: IBinder): Any? {
        val methods = am.javaClass.methods.filter { it.name == "getContentProviderExternal" }
            .sortedByDescending { it.parameterTypes.size }
        for (m in methods) {
            val p = m.parameterTypes
            val res = runCatching {
                m.isAccessible = true
                when {
                    p.size == 4 &&
                        p[0] == String::class.java &&
                        p[1] == Int::class.javaPrimitiveType &&
                        IBinder::class.java.isAssignableFrom(p[2]) &&
                        p[3] == String::class.java -> {
                        m.invoke(am, authority, 0, token, "*lvng_adb*")
                    }
                    p.size == 3 &&
                        p[0] == String::class.java &&
                        p[1] == Int::class.javaPrimitiveType &&
                        IBinder::class.java.isAssignableFrom(p[2]) -> {
                        m.invoke(am, authority, 0, token)
                    }
                    else -> null
                }
            }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    private fun invokeContentProviderCall(
        provider: Any,
        authority: String,
        nonce: String,
        extras: Bundle,
        errors: MutableList<String>
    ): Boolean {
        val methods = provider.javaClass.methods.filter { it.name == "call" }
            .sortedByDescending { it.parameterTypes.size }

        val attrSource = buildShellAttributionSource()
        for (m in methods) {
            val p = m.parameterTypes
            try {
                m.isAccessible = true
                when {
                    // Android 12–16 (API 31–36): call(AttributionSource, String authority, String method, String arg, Bundle extras)
                    p.size == 5 &&
                        attrSource != null &&
                        p[0].name == "android.content.AttributionSource" &&
                        p[1] == String::class.java &&
                        p[2] == String::class.java &&
                        p[3] == String::class.java &&
                        p[4] == Bundle::class.java -> {
                        m.invoke(provider, attrSource, authority, LvngAdbBinderProvider.METHOD_SUBMIT_BINDER, nonce, extras)
                        return true
                    }
                    // Android 11 (API 30): call(String callingPkg, String attributionTag, String authority, String method, String arg, Bundle extras)
                    p.size == 6 &&
                        p[0] == String::class.java &&
                        p[1] == String::class.java &&
                        p[2] == String::class.java &&
                        p[3] == String::class.java &&
                        p[4] == String::class.java &&
                        p[5] == Bundle::class.java -> {
                        m.invoke(provider, "com.android.shell", null, authority, LvngAdbBinderProvider.METHOD_SUBMIT_BINDER, nonce, extras)
                        return true
                    }
                    // Android 10 (API 29) / fallback: call(String callingPkg, String authority, String method, String arg, Bundle extras)
                    p.size == 5 &&
                        p[0] == String::class.java &&
                        p[1] == String::class.java &&
                        p[2] == String::class.java &&
                        p[3] == String::class.java &&
                        p[4] == Bundle::class.java -> {
                        m.invoke(provider, "com.android.shell", authority, LvngAdbBinderProvider.METHOD_SUBMIT_BINDER, nonce, extras)
                        return true
                    }
                }
            } catch (t: Throwable) {
                val root = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                errors.add("${p.size}arg:${root.javaClass.simpleName}:${root.message}")
            }
        }
        return false
    }

    private fun buildShellAttributionSource(): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val builderClass = Class.forName("android.content.AttributionSource\$Builder")
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(Process.myUid())
            builderClass.getMethod("setPackageName", String::class.java).invoke(builder, "com.android.shell")
            builderClass.getMethod("build").invoke(builder)
        }.getOrNull()
    }

    private fun releaseExternalProvider(am: Any, authority: String, token: IBinder) {
        runCatching {
            am.javaClass.methods.firstOrNull {
                it.name == "removeContentProviderExternalAsUser" && it.parameterTypes.size == 3
            }?.invoke(am, authority, token, 0)
        }.onFailure {
            runCatching {
                am.javaClass.methods.firstOrNull {
                    it.name == "removeContentProviderExternal" && it.parameterTypes.size == 2
                }?.invoke(am, authority, token)
            }
        }
    }

    private fun unlockHiddenApis() {
        runCatching {
            val classArrayType = emptyArray<Class<*>>()::class.java
            val stringArrayType = emptyArray<String>()::class.java
            val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                classArrayType
            )
            val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRuntime = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "getRuntime",
                emptyArray<Class<*>>()
            ) as Method
            val setExemptions = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf<Class<*>>(stringArrayType)
            ) as Method
            getRuntime.isAccessible = true
            setExemptions.isAccessible = true
            val runtime = getRuntime.invoke(null)
            setExemptions.invoke(runtime, arrayOf("L"))
        }
    }
}
