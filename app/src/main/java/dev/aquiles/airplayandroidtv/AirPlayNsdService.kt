package dev.aquiles.airplayandroidtv
import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import java.net.InetAddress
class AirPlayNsdService(private val context:Context,private val deviceName:String,private val hwAddr:String,private val port:Int){
 private var jmdns:JmDNS?=null
 private var lock:WifiManager.MulticastLock?=null
 fun register(){Thread{
  try{
   val wm=context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
   lock=wm.createMulticastLock("LeafTouch-mDNS").also{it.setReferenceCounted(true);it.acquire()}
   val addr=NetworkAddress.localIpv4()
   jmdns=JmDNS.create(addr)
   val features="0x5A7FFEE6,0x0"
   val air=mapOf("deviceid" to hwAddr,"features" to features,"flags" to "0x4","model" to "AppleTV3,2","pi" to DeviceIdentity.pairingIdentity(hwAddr),"srcvers" to "220.68","vv" to "2","pw" to "false")
   jmdns?.registerService(ServiceInfo.create("_airplay._tcp.local.",deviceName,port,0,0,air))
   val raop=mapOf("txtvers" to "1","ch" to "2","cn" to "0,1,2,3","da" to "true","et" to "0,3,5","vv" to "2","ft" to features,"am" to "AppleTV3,2","md" to "0,1,2","rhd" to "5.6.0.0","pw" to "false","sf" to "0x4","sr" to "44100","ss" to "16","sv" to "false","tp" to "UDP","vs" to "220.68","vn" to "65537")
   jmdns?.registerService(ServiceInfo.create("_raop._tcp.local.","${hwAddr.replace(":","")}@$deviceName",port,0,0,raop))
   Log.i("LeafTouch-mDNS","Registered $deviceName on $addr")
  }catch(e:Exception){Log.e("LeafTouch-mDNS","Registration failed",e)}
 }.start()}
 fun unregister(){runCatching{jmdns?.unregisterAllServices();jmdns?.close()};jmdns=null;lock?.takeIf{it.isHeld}?.release();lock=null}
}
object NetworkAddress {
 fun localIpv4():InetAddress {
  val interfaces=java.net.NetworkInterface.getNetworkInterfaces()
  while(interfaces.hasMoreElements()){
   val n=interfaces.nextElement()
   if(n.isUp&&!n.isLoopback) {
    val a=n.inetAddresses
    while(a.hasMoreElements()){val ip=a.nextElement();if(ip is java.net.Inet4Address&&!ip.isLoopbackAddress)return ip}
   }
  }
  return InetAddress.getLoopbackAddress()
 }
}