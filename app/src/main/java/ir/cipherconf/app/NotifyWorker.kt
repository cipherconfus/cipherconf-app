package ir.cipherconf.app
import android.app.*
import android.content.*
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import org.json.JSONArray
import java.net.URL
class NotifyWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
 override fun doWork():Result{
  val prefs=applicationContext.getSharedPreferences("cipherconf",Context.MODE_PRIVATE)
  if(!prefs.getBoolean("notifyEnabled",true))return Result.success()
  val channels=try{val a=JSONArray(prefs.getString("channelsList","[\"CipherConf\"]"));(0 until a.length()).map{a.getString(it)}}catch(e:Exception){listOf("CipherConf")}
  var newCount=0;var lastChannel=""
  for(ch in channels){
   try{
    val html=URL("https://cipherconf-feed.cipherconf.workers.dev/feed?channel=$ch").readText()
    val ids=Regex("""data-post="(?i)${Regex.escape(ch)}/(\d+)"""").findAll(html).map{it.groupValues[1].toLong()}.toList()
    val maxId=ids.maxOrNull()?:continue
    val seen=prefs.getLong("lastSeen_"+ch.lowercase(),0L)
    if(seen==0L)prefs.edit().putLong("lastSeen_"+ch.lowercase(),maxId).apply()
    else if(maxId>seen){newCount+=ids.count{it>seen};lastChannel=ch;prefs.edit().putLong("lastSeen_"+ch.lowercase(),maxId).apply()}
   }catch(e:Exception){}
  }
  if(newCount>0){
   val nm=applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
   if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(NotificationChannel("posts","پست‌های جدید",NotificationManager.IMPORTANCE_DEFAULT))
   val intent=PendingIntent.getActivity(applicationContext,0,Intent(applicationContext,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
   val notif=NotificationCompat.Builder(applicationContext,"posts")
    .setSmallIcon(R.drawable.ic_bell).setContentTitle("CipherConf")
    .setContentText("$newCount پست جدید در @$lastChannel")
    .setContentIntent(intent).setAutoCancel(true).build()
   try{nm.notify(1001,notif)}catch(e:Exception){}
  }
  return Result.success()
 }
}
