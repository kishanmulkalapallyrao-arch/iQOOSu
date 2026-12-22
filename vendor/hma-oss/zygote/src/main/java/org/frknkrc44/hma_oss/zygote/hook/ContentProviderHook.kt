package org.frknkrc44.hma_oss.zygote.hook

import android.content.AttributionSource
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.v7878.unsafe.invoke.EmulatedStackFrame
import icu.nullptr.hidemyapplist.common.CollectionUtils.firstWithType
import org.frknkrc44.hma_oss.zygote.util.ContentProviderUtils.getOverriddenDatabaseName
import org.frknkrc44.hma_oss.zygote.util.Logcat.logD
import org.frknkrc44.hma_oss.zygote.util.ServiceUtils
import org.frknkrc44.hma_oss.zygote.util.SettingsCursor
import org.frknkrc44.hma_oss.zygote.util.ZLUtils.dumpArgs
import org.frknkrc44.hma_oss.zygote.util.ZLUtils.setArgument
import org.frknkrc44.hma_oss.zygote.util.ZLUtils.args
import org.frknkrc44.hma_oss.zygote.util.ZygoteConstants.CONTENT_PROVIDER_TRANSPORT_CLASS

class ContentProviderHook : IFrameworkHook {
    override val TAG = "ContentProviderHook"

    @Suppress("UNCHECKED_CAST")
    override fun load() {
        hooker.apply {
            hookAround(CONTENT_PROVIDER_TRANSPORT_CLASS, "query") { frame, proceed ->
                val arguments = frame.dumpArgs()
                val uriIdx = arguments.indexOfFirst { it is Uri }
                val uri = arguments.getOrNull(uriIdx) as? Uri
                if (uri?.authority != "settings" || uri.pathSegments.isEmpty()) return@hookAround proceed()
                val caller = getCallingPackages(frame).firstOrNull {
                    service.isAnySettingsReplacementsEnabled(it)
                } ?: return@hookAround proceed()
                val projection = arguments.getOrNull(uriIdx + 1) as? Array<String>
                // Let the provider validate every requested column and enforce permissions.
                if (projection != null && "value" !in projection) return@hookAround proceed()
                val uriName = uri.pathSegments.getOrNull(1)
                val appendName = uriName == null && projection != null && "name" !in projection
                val result = try {
                    if (appendName) frame.setArgument(uriIdx + 1, projection!! + "name")
                    proceed()
                } finally {
                    if (appendName) frame.setArgument(uriIdx + 1, projection!!)
                }
                val cursor = result as? Cursor ?: return@hookAround result
                try {
                    var filtered = 0
                    val output = SettingsCursor.copy(
                        cursor, cursor.columnCount - if (appendName) 1 else 0, uriName,
                    ) { name ->
                        val database = getOverriddenDatabaseName(uri.pathSegments[0], name)
                        service.getSpoofedSetting(caller, name, database)?.let {
                            filtered++
                            SettingsCursor.Replacement(it.value)
                        }
                    }
                    cursor.close()
                    service.increaseSettingsFilterCount(caller, filtered)
                    output
                } catch (error: Throwable) {
                    cursor.close()
                    throw error
                }
            }

            hookBefore(
                CONTENT_PROVIDER_TRANSPORT_CLASS,
                "call",
            ) { _, frame, returnValue ->
                val callingApps = getCallingPackages(frame)
                val caller = callingApps.firstOrNull { service.isAnySettingsReplacementsEnabled(it) }
                if (caller == null) return@hookBefore

                val nameIdx = frame.args.indexOfLast { it is String }
                val name = frame.args[nameIdx] as? String
                val method = frame.args[nameIdx - 1] as? String

                logD(TAG) { "@spoofSettings CALL received caller: ${callingApps.contentToString()}, method: $method, name: $name" }

                when (method) {
                    "GET_global", "GET_secure", "GET_system" -> {
                        val database = method.substring(method.indexOf('_') + 1)
                        val replacement = service.getSpoofedSetting(caller, name, database)
                        if (replacement != null) {
                            logD(TAG) { "@spoofSettings CALL $name in $database replaced for $caller" }
                            returnValue.result = Bundle().apply {
                                putString(Settings.NameValueTable.VALUE, replacement.value)
                                putInt("_generation_index", -1)
                            }

                            service.increaseSettingsFilterCount(caller)
                        }
                    }
                }
            }
        }
    }

    private fun getCallingPackages(frame: EmulatedStackFrame): Array<String> = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val attrSource = frame.args.firstWithType<AttributionSource>()
            arrayOf(attrSource.packageName!!)
        } else {
            arrayOf(frame.args.firstWithType<String>())
        }
    } catch (_: Throwable) {
        ServiceUtils.getCallingApps(pms)
    }
}
