package ir.cipherconf.app
import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.widget.RemoteViews
class CipherWidget:AppWidgetProvider(){
 override fun onUpdate(context:Context,mgr:AppWidgetManager,ids:IntArray){
  val prefs=context.getSharedPreferences("cipherconf",Context.MODE_PRIVATE)
  for(id in ids){
   val views=RemoteViews(context.packageName,R.layout.widget_cipher)
   views.setTextViewText(R.id.widget_dns,prefs.getString("widgetDns","DNS: —"))
   views.setTextViewText(R.id.widget_post,prefs.getString("widgetPost","آخرین پست کانال اینجا نشان داده می‌شود"))
   val intent=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
   views.setOnClickPendingIntent(R.id.widget_root,intent)
   mgr.updateAppWidget(id,views)
  }
 }
}
