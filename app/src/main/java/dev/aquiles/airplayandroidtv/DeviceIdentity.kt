package dev.aquiles.airplayandroidtv
import android.content.Context
import android.provider.Settings
import java.net.NetworkInterface
import java.util.UUID
object DeviceIdentity {
 private const val PRIVACY_MAC="02:00:00:00:00:00"
 fun resolveHardwareAddress(context:Context):String {
  networkHardwareAddress()?.let{return it}
  Settings.Secure.getString(context.contentResolver,Settings.Secure.ANDROID_ID)?.takeIf{it.isNotBlank()}?.let{return androidIdToMac(it)}
  val p=context.getSharedPreferences("device_identity",Context.MODE_PRIVATE)
  p.getString("hw_addr",null)?.let{return it}
  val bytes=ByteArray(6){i->if(i==0)0x02.toByte() else (Math.random()*256).toInt().toByte()}
  return bytes.joinToString(":"){"%02X".format(it)}.also{p.edit().putString("hw_addr",it).apply()}
 }
 fun pairingIdentity(hwAddr:String)=UUID.nameUUIDFromBytes(hwAddr.uppercase().toByteArray()).toString()
 private fun networkHardwareAddress():String? {
  val names=listOf("wlan0","eth0","ap0")
  for(n in names){format(NetworkInterface.getByName(n)?.hardwareAddress)?.let{return it}}
  return runCatching { NetworkInterface.getNetworkInterfaces().asSequence().filter{it.isUp&&!it.isLoopback&&!it.isVirtual}.mapNotNull{format(it.hardwareAddress)}.firstOrNull() }.getOrNull()
 }
 private fun format(b:ByteArray?):String? {
  if(b==null||b.size!=6||b.all{it==0.toByte()})return null
  val s=b.joinToString(":"){"%02X".format(it)}
  return s.takeUnless{it.equals(PRIVACY_MAC,true)}
 }
 private fun androidIdToMac(id:String):String {
  val b=id.toByteArray();val m=ByteArray(6){i->b[(i*7+b.size)%b.size]}
  m[0]=(m[0].toInt() and 0xFC or 0x02).toByte()
  return m.joinToString(":"){"%02X".format(it)}
 }
}