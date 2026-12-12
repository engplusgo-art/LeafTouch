package dev.aquiles.airplayandroidtv
import android.content.Context
import android.os.Build
import android.provider.Settings
object DeviceNameResolver {
 fun getDisplayName(context:Context):String = runCatching{Settings.Global.getString(context.contentResolver,Settings.Global.DEVICE_NAME)}.getOrNull()?.trim()?.takeIf{it.isNotEmpty()} ?: Build.MODEL.ifBlank{"Android"}
}