package ir.cipherconf.app

import android.app.Activity
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.text.*
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import androidx.core.content.FileProvider
import androidx.work.*
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import org.json.*
import java.io.*
import java.net.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.*
import kotlin.math.*

data class DocFile(val name:String,val size:String,val msgId:String,val url:String)
data class Post(val id:String,val text:String,val date:String,val views:String,val photos:List<String>,val videos:List<String>,val docs:List<DocFile>)
data class ResolverResult(val entry:String,val latency:Long?,val error:String?)

class MainActivity: AppCompatActivity(){
 private val prefs by lazy{getSharedPreferences("cipherconf",MODE_PRIVATE)}
 private val defaults=listOf("https://1.1.1.1/dns-query","https://8.8.8.8/resolve","1.1.1.1","8.8.8.8","9.9.9.9","94.140.14.14","208.67.222.222","8.8.4.4")
 private fun feedUrl()="https://cipherconf-feed.cipherconf.workers.dev/feed?channel=$currentChannel"
 private var channels=mutableListOf("CipherConf")
 private var currentChannel="CipherConf"
 private val workerHost="cipherconf-feed.cipherconf.workers.dev"
 private var resolvers=mutableListOf<String>()
 private var results=mapOf<String,ResolverResult>()
 private var selected:String?=null
 private var selectedLatency:Long?=null
 private var fallbackUsed=false
 private var posts=listOf<Post>()
 private var tab="posts"
 private var query=""
 private var dnsQuery=""
 @Volatile private var testCancelled=false
 private lateinit var content:LinearLayout
 private lateinit var statusText:TextView
 private lateinit var serverText:TextView
 private lateinit var latencyText:TextView
 private lateinit var latencyQuality:TextView
 private lateinit var serverName:TextView
 private lateinit var badgeText:TextView
 private lateinit var dotView:View
 private lateinit var navRow:LinearLayout
 private var bellBadge:TextView?=null
 private var searchInput:EditText?=null
 private var notifChecked=false
 private var postFilter="all"
 private var showFavorites=false
 private var offline=false
 private var loadingOlder=false
 private var updateChecked=false
 private var lightMode=false
 private var accentIdx=0
 private val configResults=mutableMapOf<String,String>()
 private var globalResults=listOf<Triple<String,Post,String>>()
 private var globalQuery=""
 private var dnsProvider="all"
 private var healthyToday=listOf<Pair<String,String>>()
 private fun accents()=listOf(
  Color.parseColor("#22D3EE") to Color.parseColor("#2563EB"),
  Color.parseColor("#A78BFA") to Color.parseColor("#7C3AED"),
  Color.parseColor("#34D399") to Color.parseColor("#059669"),
  Color.parseColor("#FB923C") to Color.parseColor("#EA580C"),
  Color.parseColor("#F472B6") to Color.parseColor("#DB2777"))
 private fun acc1()=accents()[accentIdx.coerceIn(0,4)].first
 private fun acc2()=accents()[accentIdx.coerceIn(0,4)].second
 private fun ink()=if(lightMode)Color.parseColor("#0B1F42") else Color.WHITE
 private fun subInk()=if(lightMode)Color.parseColor("#33507E") else Color.parseColor("#A9C2E8")
 private val exec=Executors.newCachedThreadPool()
 private val imgMemCache=object:android.util.LruCache<String,Bitmap>(24*1024*1024){override fun sizeOf(k:String,v:Bitmap)=v.byteCount}
 private val main=Handler(Looper.getMainLooper())

 override fun onCreate(b:Bundle?){super.onCreate(b)
  window.decorView.layoutDirection=View.LAYOUT_DIRECTION_RTL
  lightMode=prefs.getBoolean("lightMode",false);accentIdx=prefs.getInt("accentIdx",0)
  if(prefs.getBoolean("appLock",false)){showLockScreen();return}
  initApp()
 }
 private fun showLockScreen(){
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.parseColor("#0A1F42"),Color.parseColor("#020617")));setPadding(dp(24),dp(24),dp(24),dp(24))}
  root.addView(icon(R.drawable.ic_shield,54,Color.parseColor("#38BDF8")))
  root.addView(spacer(14))
  root.addView(tv("CipherConf قفل است",19f,Color.WHITE,true).apply{gravity=Gravity.CENTER})
  root.addView(spacer(8))
  root.addView(tv("با اثر انگشت یا رمز گوشی باز کن",14f,Color.parseColor("#A9C2E8")).apply{gravity=Gravity.CENTER})
  root.addView(spacer(18))
  root.addView(btn("باز کردن قفل",true){authenticate{initApp()}})
  setContentView(root)
  authenticate{initApp()}
 }
 private fun authenticate(onOk:()->Unit){
  val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
   override fun onAuthenticationSucceeded(r:BiometricPrompt.AuthenticationResult){onOk()}
   override fun onAuthenticationError(code:Int,msg:CharSequence){if(code!=BiometricPrompt.ERROR_NEGATIVE_BUTTON&&code!=BiometricPrompt.ERROR_USER_CANCELED)toast("احراز هویت نشد: $msg")}
  })
  val info=BiometricPrompt.PromptInfo.Builder().setTitle("قفل CipherConf").setSubtitle("اثر انگشت یا رمز گوشی").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
  try{prompt.authenticate(info)}catch(e:Exception){toast("قفل روی این گوشی در دسترس نیست");onOk()}
 }
 private fun initApp(){
  resolvers=(prefs.getStringSet("resolvers",null)?.toList()?:defaults).toMutableList()
  if(prefs.getInt("cfgVer",1)<2){defaults.forEach{if(!resolvers.contains(it))resolvers.add(0,it)};prefs.edit().putInt("cfgVer",2).putStringSet("resolvers",resolvers.toSet()).apply()}
  selected=prefs.getString("selected",null)
  try{val ca=JSONArray(prefs.getString("channelsList","[\"CipherConf\"]"));channels=(0 until ca.length()).map{ca.getString(it)}.toMutableList()}catch(e:Exception){}
  if(!channels.any{it.equals("CipherConf",true)})channels.add(0,"CipherConf")
  val startCh=prefs.getString("startChannel",null)
  currentChannel=if(startCh!=null&&channels.any{it.equals(startCh,true)})startCh else prefs.getString("currentChannel","CipherConf")?:"CipherConf"
  healthyToday=try{val a=JSONArray(prefs.getString("healthyToday","[]"));(0 until a.length()).map{val o=a.getJSONObject(it);o.optString("cfg") to o.optString("res")}}catch(e:Exception){emptyList()}
  loadCache()
  buildUi()
  scheduleNotifications()
  checkUpdate()
  startFlow()
 }
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun shade(c:Int,f:Float):Int{
  fun ch(v:Int):Int{return if(f>=0)(v+(255-v)*f).toInt().coerceIn(0,255) else (v*(1+f)).toInt().coerceIn(0,255)}
  return Color.argb(Color.alpha(c),ch(Color.red(c)),ch(Color.green(c)),ch(Color.blue(c)))
 }
 private fun glass(colors:IntArray,r:Int,stroke:Int):LayerDrawable{
  val base=GradientDrawable(GradientDrawable.Orientation.TL_BR,colors).apply{cornerRadius=dp(r).toFloat();setStroke(dp(1),stroke)}
  val sheen=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Color.parseColor("#24FFFFFF"),Color.parseColor("#08FFFFFF"),Color.TRANSPARENT)).apply{cornerRadius=dp(r).toFloat()}
  val rim=GradientDrawable().apply{cornerRadius=dp(r).toFloat();setColor(Color.TRANSPARENT);setStroke(dp(1),Color.parseColor("#407DD3FC"))}
  return LayerDrawable(arrayOf(base,sheen,rim)).apply{setLayerInset(1,dp(1),dp(1),dp(1),dp(1));setLayerInset(2,dp(1),dp(1),dp(1),dp(1))}
 }
 private fun bg(c:Int,r:Int=18,stroke:Int?=null):Drawable{
  if(c==Color.TRANSPARENT)return GradientDrawable().apply{cornerRadius=dp(r).toFloat();setColor(c)}
  val translucent=Color.argb(maxOf(Color.alpha(c),205),Color.red(c),Color.green(c),Color.blue(c))
  return glass(intArrayOf(shade(translucent,.08f),translucent,shade(translucent,-.18f)),r,stroke?:Color.parseColor("#337DD3FC"))
 }
 private fun gradBg(c1:Int,c2:Int,r:Int=18):Drawable=glass(intArrayOf(shade(c1,.14f),c1,c2,shade(c2,-.12f)),r,Color.parseColor("#597DD3FC"))
 private fun pressFx(v:View){v.setOnTouchListener{view,ev->when(ev.action){MotionEvent.ACTION_DOWN->view.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()};false}}
 private fun tv(t:String,size:Float=15f,color:Int=Color.WHITE,bold:Boolean=false):TextView=TextView(this).apply{text=t;textSize=size;setTextColor(if(color==Color.WHITE)ink() else color);if(bold)setTypeface(typeface,Typeface.BOLD);setLineSpacing(0f,1.25f)}
 private fun btn(t:String,primary:Boolean=false,click:()->Unit):Button=Button(this).apply{text=t;textSize=13f;isAllCaps=false;setTextColor(Color.WHITE);background=StateListDrawable().apply{addState(intArrayOf(android.R.attr.state_pressed),if(primary)gradBg(Color.parseColor("#0284C7"),Color.parseColor("#1D4ED8"),14)else bg(Color.parseColor("#122A57"),14,Color.parseColor("#7DD3FC")));addState(intArrayOf(),if(primary)gradBg(acc1(),acc2(),14)else bg(Color.parseColor("#0D2148"),14,Color.parseColor("#5B9BD5")))};setPadding(dp(12),0,dp(12),0);minHeight=dp(40);minimumHeight=dp(40);maxLines=1;elevation=dp(3).toFloat();stateListAnimator=null;pressFx(this);setOnClickListener{click()}}
 private fun card():LinearLayout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=if(lightMode)glass(intArrayOf(Color.parseColor("#F2FFFFFF"),Color.parseColor("#E8EAF2FF"),Color.parseColor("#F2DCE9FF")),20,Color.parseColor("#407DD3FC")) else glass(intArrayOf(Color.parseColor("#E60D2148"),Color.parseColor("#E6081836"),Color.parseColor("#F2040E24")),20,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(10),dp(12),dp(10));elevation=dp(4).toFloat();layoutParams=LinearLayout.LayoutParams(-1,-2).apply{setMargins(0,0,0,dp(9))}}
 private fun row():LinearLayout=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
 private fun spacer(h:Int)=View(this).apply{layoutParams=LinearLayout.LayoutParams(-1,dp(h))}

 private fun icon(res:Int,size:Int=22,tint:Int=Color.WHITE)=ImageView(this).apply{setImageResource(res);setColorFilter(tint);layoutParams=LinearLayout.LayoutParams(dp(size),dp(size))}
 private fun setStatus(title:String,connected:Boolean){
  if(!::statusText.isInitialized)return
  statusText.text=title
  badgeText.text=if(connected)"✓ متصل" else "در حال اتصال"
  badgeText.setTextColor(Color.parseColor(if(connected)"#4ADE80" else "#FACC15"))
  dotView.background=bg(Color.parseColor(if(connected)"#22C55E" else "#FACC15"),10)
  serverText.text=selected?.replace("https://","")?.substringBefore("/")?:"—"
  if(::serverName.isInitialized)serverName.text=when(serverText.text.toString()){"1.1.1.1"->"Cloudflare";"8.8.8.8","8.8.4.4"->"Google";"9.9.9.9"->"Quad9";"94.140.14.14"->"AdGuard";"208.67.222.222"->"OpenDNS";else->"resolver فعال"}
  latencyText.text=if(selectedLatency!=null)"${selectedLatency}ms" else "—"
  if(::latencyQuality.isInitialized)latencyQuality.text=when{selectedLatency==null->"—";selectedLatency!!<80->"عالی";selectedLatency!!<200->"خوب";selectedLatency!!<500->"متوسط";else->"کند"}
 }
 private fun buildUi(){
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=GradientDrawable(GradientDrawable.Orientation.TL_BR,if(lightMode)intArrayOf(Color.parseColor("#EAF2FF"),Color.parseColor("#DCE9FF"),Color.parseColor("#EEF4FF")) else intArrayOf(Color.parseColor("#0A1F42"),Color.parseColor("#050F26"),Color.parseColor("#020617"),Color.parseColor("#0B1030")));setPadding(dp(12),dp(10),dp(12),dp(8))}
  val head=row()
  val logo=LinearLayout(this).apply{gravity=Gravity.CENTER;background=gradBg(Color.parseColor("#22D3EE"),Color.parseColor("#7C3AED"),16);elevation=dp(12).toFloat();layoutParams=LinearLayout.LayoutParams(dp(44),dp(44))}
  logo.addView(icon(R.drawable.ic_shield,24));head.addView(logo)
  val titleBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(10),0,dp(6),0)}}
  titleBox.addView(tv("CipherConf",19f,Color.WHITE,true))
  titleBox.addView(tv("کانال تلگرام | کانفیگ و DNS",11f,Color.parseColor("#93C5FD")).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
  head.addView(titleBox)
  fun circle(res:Int,click:()->Unit)=LinearLayout(this).apply{gravity=Gravity.CENTER;background=bg(Color.parseColor("#16325F"),999,Color.parseColor("#7DD3FC"));elevation=dp(8).toFloat();layoutParams=LinearLayout.LayoutParams(dp(40),dp(40)).apply{setMargins(dp(5),0,0,0)};isClickable=true;pressFx(this);setOnClickListener{click()};addView(icon(res,20))}
  head.addView(circle(R.drawable.ic_search){tab="posts";render();searchInput?.let{it.requestFocus();it.setSelection(it.text.length);(getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(it,0)}})
  val bellBox=FrameLayout(this).apply{layoutParams=LinearLayout.LayoutParams(dp(38),dp(38)).apply{setMargins(dp(5),0,0,0)}}
  bellBox.addView(circle(R.drawable.ic_bell){tab="notifications";render()}.apply{layoutParams=FrameLayout.LayoutParams(dp(38),dp(38))})
  bellBadge=tv("",10f,Color.WHITE,true).apply{background=bg(Color.parseColor("#EF4444"),10);gravity=Gravity.CENTER;setPadding(dp(4),0,dp(4),0);visibility=View.GONE;layoutParams=FrameLayout.LayoutParams(-2,dp(16),Gravity.TOP or Gravity.END)}
  bellBox.addView(bellBadge);head.addView(bellBox);updateBellBadge()
  head.addView(circle(R.drawable.ic_refresh){startFlow()})
  root.addView(head);root.addView(spacer(10))
  // Big glass DNS status card (mockup)
  val sc=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=glass(intArrayOf(Color.parseColor("#F20D2B5E"),Color.parseColor("#E6081B3D"),Color.parseColor("#F2030B1F")),22,Color.parseColor("#597DD3FC"));elevation=dp(6).toFloat();setPadding(dp(13),dp(11),dp(13),dp(11));layoutParams=LinearLayout.LayoutParams(-1,-2).apply{setMargins(0,0,0,dp(8))}}
  val top=row()
  dotView=View(this).apply{layoutParams=LinearLayout.LayoutParams(dp(14),dp(14));background=bg(Color.parseColor("#FACC15"),7)}
  top.addView(dotView)
  statusText=tv("در حال بررسی DNS…",17f,Color.WHITE,true).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,dp(8),0)}}
  top.addView(statusText)
  badgeText=tv("در حال اتصال",12f,Color.parseColor("#FACC15"),true).apply{background=bg(Color.parseColor("#123524"),12);setPadding(dp(10),dp(4),dp(10),dp(4))}
  top.addView(badgeText);sc.addView(top);sc.addView(spacer(8))
  val inner=row()
  fun innerBox(iconRes:Int,label:String,value:TextView,sub:TextView):LinearLayout{
   val b=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=glass(intArrayOf(Color.parseColor("#E6123266"),Color.parseColor("#D90A1F45"),Color.parseColor("#E605122B")),16,Color.parseColor("#407DD3FC"));elevation=dp(3).toFloat();setPadding(dp(10),dp(9),dp(10),dp(10));layoutParams=LinearLayout.LayoutParams(0,dp(106),1f)}
   val r=row();val chip=LinearLayout(this).apply{gravity=Gravity.CENTER;background=gradBg(Color.parseColor("#0369A1"),Color.parseColor("#1E40AF"),9);elevation=dp(6).toFloat();layoutParams=LinearLayout.LayoutParams(dp(28),dp(28))};chip.addView(icon(iconRes,16));r.addView(chip)
   r.addView(tv(label,12f,Color.parseColor("#93C5FD")).apply{maxLines=1;gravity=Gravity.CENTER_VERTICAL;textAlignment=View.TEXT_ALIGNMENT_VIEW_START;setPadding(0,0,dp(2),0);layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(0,0,dp(9),0)}})
   b.addView(r);b.addView(spacer(6));b.addView(value);b.addView(spacer(2));b.addView(sub);return b
  }
  serverText=tv("—",17f,Color.WHITE,true).apply{textDirection=View.TEXT_DIRECTION_LTR;maxLines=1;ellipsize=TextUtils.TruncateAt.END}
  latencyText=tv("—",17f,Color.WHITE,true).apply{textDirection=View.TEXT_DIRECTION_LTR;maxLines=1}
  serverName=tv("resolver فعال",12f,Color.parseColor("#A9C2E8")).apply{maxLines=1;setLineSpacing(0f,1.15f);includeFontPadding=true}
  inner.addView(innerBox(R.drawable.ic_globe,"سریع‌ترین سرور",serverText,serverName))
  inner.addView(View(this).apply{layoutParams=LinearLayout.LayoutParams(dp(10),1)})
  latencyQuality=tv("—",12f,Color.parseColor("#4ADE80"),true).apply{maxLines=1;setLineSpacing(0f,1.15f);includeFontPadding=true}
  inner.addView(innerBox(R.drawable.ic_speed,"تأخیر",latencyText,latencyQuality))
  sc.addView(inner);sc.addView(spacer(8))
  val bottom=row()
  bottom.addView(icon(R.drawable.ic_shield,18,Color.parseColor("#38BDF8")))
  bottom.addView(tv("DNS رمزنگاری‌شده و امن",13f,Color.parseColor("#C7D8F5")).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,dp(6),0)}})
  bottom.addView(btn("سنجش سرعت"){startFlow()})
  sc.addView(bottom);root.addView(sc)
  val scroll=ScrollView(this).apply{layoutParams=LinearLayout.LayoutParams(-1,0,1f);isFillViewport=true}
  content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
  scroll.addView(content);root.addView(scroll)
  navRow=row().apply{background=glass(intArrayOf(Color.parseColor("#F20D2148"),Color.parseColor("#E6081836"),Color.parseColor("#F2030B1F")),24,Color.parseColor("#407DD3FC"));elevation=dp(6).toFloat();setPadding(dp(5),dp(5),dp(5),dp(5));layoutParams=LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(2),dp(4),dp(2),dp(2))}}
  root.addView(navRow)
  setContentView(root)
  render()
 }
 private fun renderNav(){
  navRow.removeAllViews()
  listOf(Triple("posts","پست‌ها",R.drawable.ic_posts),Triple("channels","کانال‌ها",R.drawable.ic_channels),Triple("dns","DNS",R.drawable.ic_globe),Triple("downloads","دانلودها",R.drawable.ic_download),Triple("settings","تنظیمات",R.drawable.ic_settings)).forEach{(k,label,res)->
   val active=tab==k
   val item=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;isClickable=true;setPadding(0,dp(4),0,dp(4));background=if(active)gradBg(acc1(),acc2(),14) else bg(Color.TRANSPARENT,999);elevation=if(active)dp(9).toFloat() else 0f;pressFx(this);layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),0,dp(3),0)};setOnClickListener{tab=k;render()}}
   item.addView(icon(res,18,if(active)Color.WHITE else Color.parseColor("#93C5FD")))
   item.addView(tv(label,10f,if(active)Color.WHITE else Color.parseColor("#93C5FD"),active).apply{maxLines=1;gravity=Gravity.CENTER})
   navRow.addView(item)
  }
 }
 private fun render(){renderNav();content.removeAllViews();when(tab){"posts"->renderPosts();"notifications"->renderNotifications();"channels"->renderChannels();"dns"->renderDns();"downloads"->renderDownloads();else->renderSettings()}}
 private fun toast(t:String)=Toast.makeText(this,t,Toast.LENGTH_SHORT).show()

 private class GlassHandle(val dlg:android.app.Dialog,val bar:ProgressBar?,val pct:TextView?,val msg:TextView){
  fun update(progress:Int,total:Int,message:String?=null){
   if(message!=null)msg.text=message
   if(bar!=null&&total>0){bar.max=total;bar.progress=progress;val pc=(progress*100L/total).toInt();pct?.text="$pc٪"}
  }
  fun setMessage(m:String){msg.text=m}
  fun dismiss(){try{dlg.dismiss()}catch(e:Exception){}}
 }
 private fun glassDialog(title:String,message:String,showProgress:Boolean=false,cancelable:Boolean=false,primaryText:String?=null,primary:(() -> Unit)?=null,secondaryText:String?=null,secondary:(() -> Unit)?=null):GlassHandle{
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL;background=glass(intArrayOf(Color.parseColor("#F20D2B5E"),Color.parseColor("#E6081B3D"),Color.parseColor("#F2030B1F")),24,Color.parseColor("#807DD3FC"));elevation=dp(14).toFloat();setPadding(dp(18),dp(16),dp(18),dp(16))}
  box.addView(tv(title,17f,Color.WHITE,true))
  box.addView(spacer(6))
  val msg=tv(message,14f,Color.parseColor("#C7D8F5"));box.addView(msg)
  var bar:ProgressBar?=null;var pct:TextView?=null
  if(showProgress){
   box.addView(spacer(12))
   bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=0;layoutParams=LinearLayout.LayoutParams(-1,dp(10))
    progressDrawable=LayerDrawable(arrayOf(
     GradientDrawable().apply{cornerRadius=dp(6).toFloat();setColor(Color.parseColor("#16325F"))},
     ClipDrawable(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(Color.parseColor("#22D3EE"),Color.parseColor("#2563EB"))).apply{cornerRadius=dp(6).toFloat()},Gravity.START,ClipDrawable.HORIZONTAL)
    )).apply{setId(0,android.R.id.background);setId(1,android.R.id.progress)}
   }
   box.addView(bar)
   pct=tv("۰٪",13f,Color.parseColor("#7DD3FC"),true).apply{gravity=Gravity.CENTER}
   box.addView(spacer(4));box.addView(pct)
  }
  lateinit var handle:GlassHandle
  if(primaryText!=null||secondaryText!=null){
   box.addView(spacer(14));val r=row()
   if(primaryText!=null)r.addView(btn(primaryText,true){handle.dismiss();primary?.invoke()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
   if(secondaryText!=null)r.addView(btn(secondaryText){handle.dismiss();secondary?.invoke()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,0,0)}})
   box.addView(r)
  }
  val dlg=android.app.Dialog(this).apply{requestWindowFeature(Window.FEATURE_NO_TITLE);setContentView(box);setCancelable(cancelable);window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));window?.setLayout((resources.displayMetrics.widthPixels*0.88).toInt(),-2)}
  handle=GlassHandle(dlg,bar,pct,msg);dlg.show();return handle
 }

 // ---------- DNS ----------
 private fun isIp(s:String)=s.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) && s.split(".").all{it.toIntOrNull() in 0..255}
 private fun validEntry(s:String):Boolean{val v=s.trim();return v.startsWith("https://")||isIp(v)||v.matches(Regex("""[A-Za-z0-9.-]+\.[A-Za-z]{2,}(:\d+)?"""))}
 private fun dnsQueryPacket(host:String,id:Int):ByteArray{
  val out=ByteArrayOutputStream();fun w16(v:Int){out.write(v shr 8);out.write(v and 255)}
  w16(id);w16(0x0100);w16(1);w16(0);w16(0);w16(0)
  host.trim('.').split('.').forEach{out.write(it.length);out.write(it.toByteArray())}
  out.write(0);w16(1);w16(1);return out.toByteArray()
 }
 private fun parseDnsAnswers(data:ByteArray,len:Int):List<InetAddress>{
  if(len<12)return emptyList()
  fun u16(o:Int)=((data[o].toInt() and 255) shl 8) or (data[o+1].toInt() and 255)
  val qd=u16(4);val an=u16(6);var off=12
  fun skipName(o:Int):Int{var p=o;while(p<len){val l=data[p].toInt() and 255;if(l==0)return p+1;if(l and 0xC0==0xC0)return p+2;p+=l+1};return p}
  repeat(qd){off=skipName(off)+4}
  val res=mutableListOf<InetAddress>()
  repeat(an){if(off>=len)return@repeat;off=skipName(off);if(off+10>len)return@repeat;val type=u16(off);val rdlen=u16(off+8);off+=10;if(type==1&&rdlen==4&&off+4<=len)res.add(InetAddress.getByAddress(data.copyOfRange(off,off+4)));off+=rdlen}
  return res
 }
 private fun isBadIp(a:InetAddress):Boolean{
  val b=a.address;if(b.size!=4)return true
  val x=b.map{it.toInt() and 255}
  if(x[0]==10||x[0]==127||x[0]==0)return true
  if(x[0]==172&&x[1] in 16..31)return true
  if(x[0]==192&&x[1]==168)return true
  if(x[0]==169&&x[1]==254)return true
  if(x[0]==100&&x[1] in 64..127)return true
  if(x[0]>=224)return true
  if(x[0]==198&&(x[1]==18||x[1]==19))return true
  if(x[0]==192&&x[1]==0)return true
  if(x[0]==198&&x[1]==51)return true
  if(x[0]==203&&x[1]==0)return true
  return false
 }
 private fun clean(ips:List<InetAddress>)=ips.filter{!isBadIp(it)}
 private fun resolveVia(entry:String,host:String):List<InetAddress>{
  if(entry.startsWith("https://")){
   val sep=if(entry.contains("?"))"&"else"?"
   val url="$entry${sep}name=${URLEncoder.encode(host,"UTF-8")}&type=A"
   val req=Request.Builder().url(url).header("Accept","application/dns-json").build()
   OkHttpClient.Builder().connectTimeout(4,TimeUnit.SECONDS).readTimeout(4,TimeUnit.SECONDS).build().newCall(req).execute().use{r->
    if(!r.isSuccessful)throw IOException("DoH ${r.code}")
    val j=JSONObject(r.body?.string()?:"{}");val arr=j.optJSONArray("Answer")?:JSONArray();val out=mutableListOf<InetAddress>()
    for(i in 0 until arr.length()){val a=arr.getJSONObject(i);if(a.optInt("type")==1){val ip=a.optString("data");if(isIp(ip))out.add(InetAddress.getByName(ip))}}
    return clean(out)
   }
  }
  val hostPart=entry.substringBefore(":");val port=entry.substringAfter(":", "53").toIntOrNull()?:53
  val server=if(isIp(hostPart))InetAddress.getByName(hostPart)else InetAddress.getByName(hostPart)
  val id=Random().nextInt(65536);val packet=dnsQueryPacket(host,id)
  DatagramSocket().use{sock->sock.soTimeout=3500;sock.send(DatagramPacket(packet,packet.size,server,port));val buf=ByteArray(2048);val resp=DatagramPacket(buf,buf.size);sock.receive(resp);return clean(parseDnsAnswers(buf,resp.length))}
 }
 private fun testResolver(entry:String):ResolverResult{
  val t0=System.nanoTime()
  return try{val r=resolveVia(entry,workerHost);val ms=(System.nanoTime()-t0)/1_000_000;if(r.isEmpty())ResolverResult(entry,null,"پاسخ معتبر نیامد (احتمال فیلترینگ DNS)")else ResolverResult(entry,ms,null)}
  catch(e:Exception){ResolverResult(entry,null,e.message?:"خطا")}
 }
 private fun client(entry:String?=selected):OkHttpClient{
  val dns=object:Dns{override fun lookup(hostname:String):List<InetAddress>{
   if(isIp(hostname))return listOf(InetAddress.getByName(hostname))
   if(entry!=null){val r=resolveVia(entry,hostname);if(r.isNotEmpty())return r;throw UnknownHostException("DNS معتبر برای $hostname از $entry نیامد")}
   val sys=clean(Dns.SYSTEM.lookup(hostname));if(sys.isEmpty())throw UnknownHostException("DNS سیستم پاسخ فیلترشده داد");return sys
  }}
  return OkHttpClient.Builder().dns(dns).connectTimeout(10,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).followRedirects(true).build()
 }
 private fun proxied(url:String):String{
  val h=try{URI(url).host?:""}catch(e:Exception){""}
  return if(h.endsWith(".telesco.pe")||h.endsWith(".telegram-cdn.org"))
   "https://$workerHost/media?u="+URLEncoder.encode(url,"UTF-8") else url
 }
 private fun startFlow(){
  setStatus("در حال بررسی DNS…",false)
  exec.execute{
   val prio=(defaults+listOfNotNull(selected)+(prefs.getString("topResolvers","")?:"").split(",").filter{it.isNotEmpty()}).distinct().filter{resolvers.contains(it)}
   val list=(prio+resolvers).distinct().take(32)
   val futures=list.map{e->exec.submit<ResolverResult>{testResolver(e)}}
   val res=futures.map{try{it.get(6,TimeUnit.SECONDS)}catch(e:Exception){ResolverResult("?",null,"timeout")}}.filter{it.entry!="?"}
   results=res.associateBy{it.entry}
   val auto=prefs.getBoolean("autoFastest",true)
   val prevSelected=selected
   val best=res.filter{it.latency!=null}.minByOrNull{it.latency!!}
   if(auto||selected==null||results[selected]?.latency==null){selected=best?.entry;selectedLatency=best?.latency}
   else selectedLatency=results[selected]?.latency
   prefs.edit().putString("selected",selected).apply()
   main.post{
    if(prevSelected!=null&&selected!=null&&prevSelected!=selected&&(results[prevSelected]?.latency==null)){
     toast("DNS قبلی ($prevSelected) قطع شد؛ $selected خودکار جایگزین شد")
     val nl=notifList();nl.add(0,"CipherConf|0|DNS قبلی قطع شد و $selected جایگزین شد");saveNotifs(nl.take(50))
    }
    setStatus(if(selected!=null)"در حال لود پست‌ها…" else "تلاش با DNS سیستم…",false)
    render()
   }
   loadPosts()
  }
 }
 // ---------- Posts ----------
 private fun loadCache(){try{val s=prefs.getString("postsCache_"+currentChannel.lowercase(),prefs.getString("postsCache",null))?:return;val arr=JSONArray(s);posts=(0 until arr.length()).map{val o=arr.getJSONObject(it)
  val photos=mutableListOf<String>();o.optJSONArray("photos")?.let{a->for(i in 0 until a.length())photos.add(a.getString(i))};if(photos.isEmpty())o.optString("photo").ifEmpty{null}?.let{photos.add(it)}
  val videos=mutableListOf<String>();o.optJSONArray("videos")?.let{a->for(i in 0 until a.length())videos.add(a.getString(i))};if(videos.isEmpty())o.optString("video").ifEmpty{null}?.let{videos.add(it)}
  val docs=mutableListOf<DocFile>();o.optJSONArray("docs")?.let{a->for(i in 0 until a.length()){val d=a.getJSONObject(i);docs.add(DocFile(d.optString("name"),d.optString("size"),d.optString("msgId"),d.optString("url")))}}
  Post(o.getString("id"),o.getString("text"),o.optString("date"),o.optString("views"),photos,videos,docs)}}catch(e:Exception){}}
 private fun saveCache(){val arr=JSONArray();posts.forEach{p->arr.put(JSONObject().put("id",p.id).put("text",p.text).put("date",p.date).put("views",p.views).put("photos",JSONArray(p.photos)).put("videos",JSONArray(p.videos)).put("docs",JSONArray(p.docs.map{d->JSONObject().put("name",d.name).put("size",d.size).put("msgId",d.msgId).put("url",d.url)})))};prefs.edit().putString("postsCache_"+currentChannel.lowercase(),arr.toString()).apply()}
 private fun loadPosts(){
  val candidates=results.values.filter{it.latency!=null}.sortedBy{it.latency}.map{it.entry}.toMutableList()
  if(selected!=null){candidates.remove(selected);candidates.add(0,selected!!)}
  val attempts=mutableListOf<Pair<String?,String>>()
  candidates.forEach{attempts.add(it to feedUrl())}
  candidates.forEach{attempts.add(it to "https://t.me/s/$currentChannel")}
  attempts.add(null to feedUrl())
  var lastErr="نامشخص"
  for((entry,url) in attempts){
   try{
    val req=Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 14)").build()
    client(entry).newCall(req).execute().use{r->
     if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
     val parsed=parsePosts(r.body?.string()?:"",currentChannel)
     if(parsed.isEmpty())throw IOException("پستی در پاسخ نبود")
     posts=parsed;offline=false;saveCache()
     if(entry!=null){selected=entry;selectedLatency=results[entry]?.latency;prefs.edit().putString("selected",entry).apply()}
     val via=if(url==feedUrl())"از مسیر امن CipherConf" else "مستقیم از تلگرام"
     markSeen(currentChannel,parsed)
     autoSavePhotos(parsed)
     if(!notifChecked){notifChecked=true;checkNewPosts()}
     main.post{
      saveDailyBest()
      setStatus("اتصال DNS متصل است",true)
      toast("${parsed.size} پست لود شد");render()
     }
     return
    }
   }catch(e:Exception){lastErr="${entry?:"سیستم"}: ${e.message}"}
  }
  offline=posts.isNotEmpty()
  main.post{setStatus(if(offline)"حالت آفلاین" else "اتصال برقرار نشد",false);toast(if(offline)"اینترنت نیست؛ پست‌های ذخیره‌شده نشان داده می‌شوند" else "لود پست‌ها نشد: $lastErr");render()}
 }
 private fun decodeEntities(s:String):String{
  var t=s.replace(Regex("<br\\s*/?>"),"\n").replace(Regex("<[^>]+>"),"")
  t=t.replace("&amp;","&").replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&#39;","'").replace("&nbsp;"," ")
  t=Regex("&#(\\d+);").replace(t){try{it.groupValues[1].toInt().toChar().toString()}catch(e:Exception){""}}
  return t.lines().map{it.trim()}.joinToString("\n").replace(Regex("\n{3,}"),"\n\n").trim()
 }
 private fun jalali(iso:String):String{
  return try{
   val d=SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US).parse(iso)?:return iso
   val cal=Calendar.getInstance(TimeZone.getTimeZone("Asia/Tehran"));cal.time=d
   var gy=cal.get(Calendar.YEAR);val gm=cal.get(Calendar.MONTH)+1;val gd=cal.get(Calendar.DAY_OF_MONTH)
   val gdm=intArrayOf(0,31,59,90,120,151,181,212,243,273,304,334)
   var jy=if(gy>1600)979 else 0;gy-=if(gy>1600)1600 else 621
   val gy2=if(gm>2)gy+1 else gy
   var days=365*gy+(gy2+3)/4-(gy2+99)/100+(gy2+399)/400-80+gd+gdm[gm-1]
   jy+=33*(days/12053);days%=12053;jy+=4*(days/1461);days%=1461
   if(days>365){jy+=(days-1)/365;days=(days-1)%365}
   val jm=if(days<186)1+days/31 else 7+(days-186)/30
   val jd=1+if(days<186)days%31 else (days-186)%30
   val hh=cal.get(Calendar.HOUR_OF_DAY);val mm=cal.get(Calendar.MINUTE)
   "%04d/%02d/%02d  %02d:%02d".format(jy,jm,jd,hh,mm)
  }catch(e:Exception){iso}
 }
 private fun parsePosts(html:String,channel:String):List<Post>{
  val out=mutableListOf<Post>()
  val chunks=html.split(Regex("data-post=\"(?i)"+Regex.escape(channel)+"/")).drop(1)
  for(chunk in chunks){
   val id=chunk.substringBefore("\"");if(!id.all{it.isDigit()})continue
   val textHtml=Regex("""tgme_widget_message_text[^>]*>(.*?)</div>\s*<div class="tgme_widget_message_(?:info|footer)""",RegexOption.DOT_MATCHES_ALL).find(chunk)?.groupValues?.get(1)
    ?:Regex("""tgme_widget_message_text[^>]*>(.*?)</div>""",RegexOption.DOT_MATCHES_ALL).find(chunk)?.groupValues?.get(1)?:""
   val text=decodeEntities(textHtml)
   val dateIso=Regex("""datetime="([^"]+)"""").find(chunk)?.groupValues?.get(1)?:""
   val views=Regex("""tgme_widget_message_views">([^<]+)<""").find(chunk)?.groupValues?.get(1)?:""
   val photos=Regex("""tgme_widget_message_photo_wrap[^>]*background-image:url\('([^']+)'\)""").findAll(chunk).map{it.groupValues[1]}.distinct().toList()
   val videos=Regex("""<video[^>]*src="([^"]+)"""").findAll(chunk).map{it.groupValues[1].replace("&amp;","&")}.distinct().toList()
   val docs=Regex("""tgme_widget_message_document_wrap" href="([^"]+)"[\s\S]*?tgme_widget_message_document_title[^>]*>([^<]+)</div>\s*<div class="tgme_widget_message_document_extra"[^>]*>([^<]*)</div>""").findAll(chunk).map{m->
    val href=m.groupValues[1];val mid=Regex("""/"""+Regex.escape(channel)+"""/(\d+)""",RegexOption.IGNORE_CASE).find(href)?.groupValues?.get(1)?:id
    DocFile(decodeEntities(m.groupValues[2]),m.groupValues[3].trim(),mid,href)
   }.toList()
   if(text.isNotEmpty()||photos.isNotEmpty()||videos.isNotEmpty()||docs.isNotEmpty())out.add(Post(id,text,jalali(dateIso),views,photos,videos,docs))
  }
  return out.reversed()
 }
 private fun cleanConfig(raw:String):String{
  var c=raw.trim().trim('<','>','"',39.toChar())
  // Telegram HTML may leave entities inside a config (e.g. &amp; between query params).
  repeat(3){
   val before=c
   c=c.replace("&amp;","&").replace("&#38;","&").replace("&#x26;","&",true)
      .replace("&lt;","<").replace("&gt;",">").replace("&quot;",34.toChar().toString())
      .replace("&#39;","'").replace("&nbsp;","")
   if(c==before)return@repeat
  }
  // Drop only sentence punctuation glued to the end; never cut query/fragment.
  while(c.isNotEmpty()&&c.last() in listOf(')',']','}',',',';')&&c.count{it=='('}<=c.count{it==')'})c=c.dropLast(1)
  return c.trim()
 }
 private fun configs(text:String)=Regex("""(vless|vmess|trojan|ss|hysteria2|tuic)://[^\s"'<>]+""").findAll(text).map{cleanConfig(it.value)}.filter{it.contains("://")}.distinct().toList()
 private fun copyText(t:String,label:String){(getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(label,t));toast("کپی شد")}
 private fun shareText(t:String){startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_TEXT,t)},"اشتراک‌گذاری"))}


 private fun favKey(ch:String,id:String)=ch.lowercase()+"|"+id
 private fun favSet():MutableSet<String> =(prefs.getStringSet("favorites",emptySet())?:emptySet()).toMutableSet()
 private fun toggleFavorite(p:Post){
  val set=favSet();val k=favKey(currentChannel,p.id)
  if(set.contains(k)){set.remove(k);toast("از علاقه‌مندی‌ها حذف شد")}else{set.add(k);toast("به علاقه‌مندی‌ها اضافه شد")}
  val data=try{JSONObject(prefs.getString("favData","{}"))}catch(e:Exception){JSONObject()}
  if(set.contains(k))data.put(k,JSONObject().put("channel",currentChannel).put("id",p.id).put("text",p.text).put("date",p.date).put("views",p.views).put("photos",JSONArray(p.photos)).put("videos",JSONArray(p.videos)).put("docs",JSONArray(p.docs.map{d->JSONObject().put("name",d.name).put("size",d.size).put("msgId",d.msgId).put("url",d.url)})))
  else data.remove(k)
  prefs.edit().putStringSet("favorites",set).putString("favData",data.toString()).apply();render()
 }
 private fun favoritePosts():List<Post>{
  val data=try{JSONObject(prefs.getString("favData","{}"))}catch(e:Exception){JSONObject()}
  return favSet().mapNotNull{k->val o=data.optJSONObject(k)?:return@mapNotNull null
   val photos=mutableListOf<String>();o.optJSONArray("photos")?.let{a->for(i in 0 until a.length())photos.add(a.getString(i))}
   val videos=mutableListOf<String>();o.optJSONArray("videos")?.let{a->for(i in 0 until a.length())videos.add(a.getString(i))}
   val docs=mutableListOf<DocFile>();o.optJSONArray("docs")?.let{a->for(i in 0 until a.length()){val d=a.getJSONObject(i);docs.add(DocFile(d.optString("name"),d.optString("size"),d.optString("msgId"),d.optString("url")))}}
   Post(o.optString("id"),o.optString("text"),o.optString("date"),o.optString("views"),photos,videos,docs)}
 }
 private fun scheduleNotifications(){
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
   requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),77)
  val mins=prefs.getInt("notifyIntervalMin",60).coerceAtLeast(15)
  val req=PeriodicWorkRequestBuilder<NotifyWorker>(mins.toLong(),TimeUnit.MINUTES).build()
  WorkManager.getInstance(this).enqueueUniquePeriodicWork("cipherconf-notify",ExistingPeriodicWorkPolicy.UPDATE,req)
 }
 private fun versionParts(v:String)=v.trim().removePrefix("v").split(".").map{it.filter{c->c.isDigit()}.toIntOrNull()?:0}
 private fun isNewer(name:String,cur:String):Boolean{
  val a=versionParts(name);val b=versionParts(cur)
  for(i in 0 until maxOf(a.size,b.size)){val x=a.getOrElse(i){0};val y=b.getOrElse(i){0};if(x!=y)return x>y}
  return false
 }
 private fun fetchViaDns(url:String,accept:String?=null):String{
  val entries=(listOfNotNull(selected)+defaults).distinct()
  var last:Exception?=null
  for(entry in entries){
   try{client(entry).newCall(Request.Builder().url(url).header("User-Agent","CipherConf-Android").apply{if(accept!=null)header("Accept",accept)}.build()).execute().use{r->
    if(r.isSuccessful)return r.body?.string()?:"";last=IOException("HTTP ${r.code}")
   }}catch(e:Exception){last=e}
  }
  throw last?:IOException("اتصال نشد")
 }
 private fun checkUpdate(manual:Boolean=false){
  if(updateChecked&&!manual)return;updateChecked=true
  exec.execute{
   var name="";var apk="";var code=0
   // 1) GitHub directly, resolved through the selected DNS resolver (filter IPs rejected in client DNS)
   try{
    val txt=fetchViaDns("https://api.github.com/repos/cipherconfus/cipherconf-app/releases/latest","application/vnd.github+json")
    val j=JSONObject(txt);name=j.optString("tag_name").removePrefix("v")
    val assets=j.optJSONArray("assets")?:JSONArray()
    for(i in 0 until assets.length()){val a=assets.getJSONObject(i);val n=a.optString("name");if(n.endsWith(".apk")){apk=a.optString("browser_download_url");break}}
   }catch(e:Exception){}
   // 2) Worker fallback, also via selected DNS first
   if(name.isEmpty()||apk.isEmpty()){
    try{
     val txt=try{fetchViaDns("https://$workerHost/update")}catch(e:Exception){fetchText("https://$workerHost/update")}
     val j=JSONObject(txt);code=j.optInt("versionCode",0);name=j.optString("versionName");apk=j.optString("apkUrl")
    }catch(e:Exception){}
   }
   val info=packageManager.getPackageInfo(packageName,0)
   val curCode=info.longVersionCode.toInt();val curName=info.versionName?:"0"
   val newer=(code>curCode)||(name.isNotEmpty()&&isNewer(name,curName))
   if(newer&&apk.isNotEmpty())main.post{
    glassDialog("نسخه جدید CipherConf","نسخه $name آماده است. دانلود و نصب شود؟",primaryText="دانلود و نصب",primary={downloadAndInstall(apk,name)},secondaryText="بعداً")
   }else if(manual)main.post{toast(if(name.isEmpty())"بررسی به‌روزرسانی نشد" else "برنامه به‌روز است")}
  }
 }
 private fun downloadAndInstall(url:String,ver:String){
  val dlg=glassDialog("دانلود نسخه $ver","در حال دانلود از گیت‌هاب با DNS انتخابی…",showProgress=true)
  exec.execute{try{
   val f=File(cacheDir,"CipherConf-$ver.apk")
   val entries=(listOfNotNull(selected)+defaults).distinct()
   var doneOk=false;var last:Exception?=null
   for(entry in entries){
    try{
     client(entry).newCall(Request.Builder().url(url).header("User-Agent","CipherConf-Android").build()).execute().use{r->
      if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
      val body=r.body?:throw IOException("بدون داده");val total=body.contentLength()
      f.outputStream().use{o->val buf=ByteArray(32768);var done=0L;val inp=body.byteStream();while(true){val n=inp.read(buf);if(n<0)break;o.write(buf,0,n);done+=n;if(total>0)main.post{dlg.update(done.toInt(),total.toInt())}}}
     }
     doneOk=true;break
    }catch(e:Exception){last=e}
   }
   if(!doneOk){
    // system DNS fallback
    client(null).newCall(Request.Builder().url(url).build()).execute().use{r->
     if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
     val body=r.body?:throw IOException("بدون داده");val total=body.contentLength()
     f.outputStream().use{o->val buf=ByteArray(32768);var done=0L;val inp=body.byteStream();while(true){val n=inp.read(buf);if(n<0)break;o.write(buf,0,n);done+=n;if(total>0)main.post{dlg.update(done.toInt(),total.toInt())}}}
    }
   }
   main.post{dlg.dismiss()
    val uri=FileProvider.getUriForFile(this,packageName+".fileprovider",f)
    try{startActivity(Intent(Intent.ACTION_VIEW).apply{setDataAndType(uri,"application/vnd.android.package-archive");addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)})}
    catch(e:Exception){toast("نصب‌کننده باز نشد")}
   }
  }catch(e:Exception){main.post{dlg.dismiss();toast("دانلود به‌روزرسانی نشد: ${e.message}")}}}
 }
 private fun loadOlder(){
  if(loadingOlder||posts.isEmpty())return;loadingOlder=true
  val before=posts.mapNotNull{it.id.toLongOrNull()}.minOrNull()?.toString()
  if(before==null){loadingOlder=false;return}
  toast("در حال لود پست‌های قدیمی‌تر…")
  exec.execute{
   var ok=false
   for(url in listOf("https://$workerHost/feed?channel=$currentChannel&before=$before","https://t.me/s/$currentChannel?before=$before")){
    try{client().newCall(Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 14)").build()).execute().use{r->
     if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
     val parsed=parsePosts(r.body?.string()?:"",currentChannel)
     val fresh=parsed.filter{np->posts.none{it.id==np.id}}
     if(fresh.isNotEmpty()){posts=(posts+fresh).distinctBy{it.id}.sortedByDescending{it.id.toLongOrNull()?:0};saveCache();ok=true}
    }}catch(e:Exception){}
    if(ok)break
   }
   loadingOlder=false
   main.post{toast(if(ok)"پست‌های قدیمی‌تر لود شد" else "پست قدیمی‌تری پیدا نشد");render()}
  }
 }
 private fun saveDailyBest(){
  val best=results.values.filter{it.latency!=null}.sortedBy{it.latency}.take(10);if(best.isEmpty())return
  val day=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
  val hist=try{JSONObject(prefs.getString("dnsHistory","{}"))}catch(e:Exception){JSONObject()}
  hist.put(day,JSONArray(best.map{JSONObject().put("entry",it.entry).put("latency",it.latency)}))
  val keys=hist.keys().asSequence().sorted().toList();keys.dropLast(30).forEach{hist.remove(it)}
  prefs.edit().putString("dnsHistory",hist.toString())
   .putString("widgetDns",(selected?:"—")+(selectedLatency?.let{"  •  ${it}ms"}?:""))
   .putString("widgetPost",posts.firstOrNull()?.text?.replace("\n"," ")?.take(90)?:"").apply()
  try{val mgr=android.appwidget.AppWidgetManager.getInstance(this);val ids=mgr.getAppWidgetIds(ComponentName(this,CipherWidget::class.java));if(ids.isNotEmpty())CipherWidget().onUpdate(this,mgr,ids)}catch(e:Exception){}
 }

 // ---------- v1.5.0 features ----------
 private fun configHostPort(cfg:String):Pair<String,Int>?{
  return try{
   if(cfg.startsWith("vmess://")){
    val raw=cfg.removePrefix("vmess://").substringBefore("#").trim()
    val pad=raw+"=".repeat((4-raw.length%4)%4)
    val j=JSONObject(String(android.util.Base64.decode(pad,android.util.Base64.DEFAULT)))
    val h=j.optString("add");val port=j.optString("port").toIntOrNull()?:j.optInt("port",0)
    if(h.isNotEmpty()&&port>0)h to port else null
   }else{
    val u=URI(cfg);val h=u.host?:return null
    val port=if(u.port>0)u.port else when{cfg.startsWith("trojan")||cfg.startsWith("vless")||cfg.startsWith("hysteria2")||cfg.startsWith("tuic")->443;else->8388}
    h to port
   }
  }catch(e:Exception){null}
 }

 private fun testOneConfig(cfg:String):String{
  val hp=configHostPort(cfg)?:return "قطع • آدرس خوانده نشد"
  return try{
   val addrs=try{resolveVia(selected?:defaults[0],hp.first)}catch(e:Exception){emptyList()}
   val addr=addrs.firstOrNull()?:InetAddress.getByName(hp.first)
   val t0=System.nanoTime();Socket().use{it.connect(InetSocketAddress(addr,hp.second),3000)}
   val ms=(System.nanoTime()-t0)/1_000_000;if(ms<300)"سالم • ${ms}ms" else "کند • ${ms}ms"
  }catch(e:Exception){"قطع"}
 }
 private fun scanHealthyToday(){
  val today=jalali(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US).format(Date())).substring(0,10)
  val todays=posts.filter{it.date.startsWith(today)}.ifEmpty{posts.take(20)}
  val cfgs=todays.flatMap{configs(it.text)}.distinct().take(40)
  if(cfgs.isEmpty()){toast("کانفیگی در پست‌های امروز نیست");return}
  val dlg=glassDialog("کانفیگ‌های سالم امروز","در حال بررسی ${cfgs.size} کانفیگ…",showProgress=true)
  exec.execute{var done=0;val ok=mutableListOf<Pair<String,String>>()
   cfgs.forEach{cfg->val r=testOneConfig(cfg);configResults[cfg]=r;if(r.startsWith("سالم")||r.startsWith("کند"))ok.add(cfg to r);done++;main.post{dlg.update(done,cfgs.size,"$done از ${cfgs.size} بررسی شد؛ ${ok.size} سالم")}}
   healthyToday=ok.sortedBy{it.second.filter{c->c.isDigit()}.toIntOrNull()?:9999}
   prefs.edit().putString("healthyToday",JSONArray(healthyToday.map{JSONObject().put("cfg",it.first).put("res",it.second)}).toString()).apply()
   main.post{dlg.dismiss();toast("${healthyToday.size} کانفیگ سالم پیدا شد");render()}
  }
 }
 private fun readSet():MutableSet<String> = (prefs.getStringSet("readPosts",emptySet())?:emptySet()).toMutableSet()
 private fun isRead(p:Post)=readSet().contains(favKey(currentChannel,p.id))
 private fun toggleRead(p:Post){val set=readSet();val k=favKey(currentChannel,p.id);if(set.contains(k))set.remove(k) else set.add(k);prefs.edit().putStringSet("readPosts",set).apply();render()}
 private fun autoSavePhotos(list:List<Post>){
  val chans=prefs.getStringSet("autoSaveChannels",emptySet())?:emptySet()
  if(!chans.any{it.equals(currentChannel,true)})return
  val done=(prefs.getStringSet("photoDl",emptySet())?:emptySet()).toMutableSet()
  val fresh=list.flatMap{post->post.photos.map{post to it}}.filter{!done.contains(it.second)}.take(30)
  if(fresh.isEmpty())return
  exec.execute{var ok=0;fresh.forEach{(post,url)->try{client().newCall(Request.Builder().url(proxied(url)).build()).execute().use{r->if(r.isSuccessful){saveToDownloads("cipherconf-${post.id}-${url.hashCode().toUInt().toString(16)}.jpg",r.body?.bytes()?:throw IOException("empty"));done.add(url);ok++}}}catch(e:Exception){}}
   prefs.edit().putStringSet("photoDl",done).apply();if(ok>0)main.post{toast("$ok عکس کانال @$currentChannel خودکار ذخیره شد")}}
 }
 private fun sharePostImage(p:Post){
  try{
   val w=1080;val lines=p.text.ifEmpty{"پست کانال @$currentChannel"}.take(700).lines().flatMap{it.chunked(42)}.take(18)
   val h=420+lines.size*54
   val bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);val cv=Canvas(bmp)
   val bgPaint=Paint().apply{shader=LinearGradient(0f,0f,w.toFloat(),h.toFloat(),Color.parseColor("#0D2148"),Color.parseColor("#020617"),Shader.TileMode.CLAMP)}
   cv.drawRect(0f,0f,w.toFloat(),h.toFloat(),bgPaint)
   val title=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE;textSize=54f;isFakeBoldText=true;textAlign=Paint.Align.RIGHT}
   val body=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.parseColor("#E2E8F0");textSize=40f;textAlign=Paint.Align.RIGHT}
   val small=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.parseColor("#7DD3FC");textSize=36f;textAlign=Paint.Align.RIGHT}
   cv.drawText("CipherConf",w-60f,100f,title);cv.drawText("@$currentChannel  •  پست ${p.id}",w-60f,165f,small)
   var y=260f;lines.forEach{cv.drawText(it,w-60f,y,body);y+=54f}
   cv.drawText("t.me/$currentChannel/${p.id}",w-60f,h-55f,small)
   val f=File(cacheDir,"post-${p.id}.png");FileOutputStream(f).use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
   val uri=FileProvider.getUriForFile(this,packageName+".fileprovider",f)
   startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply{type="image/png";putExtra(Intent.EXTRA_STREAM,uri);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)},"اشتراک‌گذاری تصویری پست"))
  }catch(e:Exception){toast("ساخت عکس پست نشد: ${e.message}")}
 }
 private fun providerLabel(entry:String):Pair<String,String>{
  val e=entry.lowercase()
  return when{
   e.contains("1.1.1.1")||e.contains("1.0.0.1")||e.contains("cloudflare")->"Cloudflare" to "آمریکا"
   e.contains("8.8.8.8")||e.contains("8.8.4.4")||e.contains("dns.google")->"Google" to "آمریکا"
   e.contains("9.9.9.9")||e.contains("149.112.112.112")||e.contains("quad9")->"Quad9" to "سوئیس"
   e.contains("94.140.14")||e.contains("94.140.15")||e.contains("adguard")->"AdGuard" to "قبرس"
   e.contains("208.67.22")||e.contains("opendns")->"OpenDNS" to "آمریکا"
   e.contains("45.90.28")||e.contains("45.90.30")||e.contains("nextdns")->"NextDNS" to "آمریکا"
   e.contains("185.228.168")||e.contains("cleanbrowsing")->"CleanBrowsing" to "آمریکا"
   e.contains("76.76.2")||e.contains("76.76.10")||e.contains("controld")->"Control D" to "کانادا"
   e.startsWith("2.188.")||e.startsWith("5.200.")||e.startsWith("78.157.")||e.startsWith("85.15.")||e.startsWith("217.218.")||e.startsWith("185.51.")||e.startsWith("185.55.")||e.startsWith("194.225.")||e.startsWith("178.22.")->"ایرانی" to "ایران"
   else->"سایر" to "نامشخص"
  }
 }
 private fun testConfigs(p:Post){
  val cfgs=configs(p.text);if(cfgs.isEmpty())return
  val dlg=glassDialog("بررسی کانفیگ‌ها","در حال بررسی ${cfgs.size} کانفیگ…",showProgress=true)
  exec.execute{
   var done=0
   cfgs.forEach{cfg->
    val res=testOneConfig(cfg)
    configResults[cfg]=res;done++
    main.post{dlg.update(done,cfgs.size,"$done از ${cfgs.size} بررسی شد")}
   }
   main.post{dlg.dismiss();toast("بررسی کانفیگ‌ها تمام شد");render()}
  }
 }
 private fun importConfig(rawCfg:String){
  val cfg=cleanConfig(rawCfg)
  if(cfg.isBlank()){toast("کانفیگی پیدا نشد");return}
  // Safety net first: config is on the clipboard whatever happens next.
  copyText(cfg,"config")
  val pkgs=listOf("com.v2ray.ang","com.v2ray.ang.fdroid")
  // Primary: explicit component to v2rayNG's UrlSchemeActivity with
  // ACTION_VIEW install-config. Package-level intents landed on the main
  // screen without importing; the explicit activity is the importer.
  val deep="v2rayng://install-config?url="+Uri.encode(cfg)
  for(pkg in pkgs){
   try{
    val view=Intent(Intent.ACTION_VIEW,Uri.parse(deep)).apply{
     component=ComponentName(pkg,"com.v2ray.ang.ui.UrlSchemeActivity")
     addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    startActivity(view);toast("کانفیگ به v2rayNG فرستاده شد و کپی هم شد");return
   }catch(e:Exception){}
  }
  // Fallback: explicit ACTION_SEND to the same importer activity.
  for(pkg in pkgs){
   try{
    val send=Intent(Intent.ACTION_SEND).apply{
     type="text/plain"
     component=ComponentName(pkg,"com.v2ray.ang.ui.UrlSchemeActivity")
     putExtra(Intent.EXTRA_TEXT,cfg)
     addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    startActivity(send);toast("کانفیگ به v2rayNG فرستاده شد و کپی هم شد");return
   }catch(e:Exception){}
  }
  for(pkg in pkgs){
   val launch=packageManager.getLaunchIntentForPackage(pkg)
   if(launch!=null){try{startActivity(launch);toast("کانفیگ کپی شد؛ در v2rayNG از + گزینه Import from Clipboard را بزن");return}catch(e:Exception){}}
  }
  toast("v2rayNG پیدا نشد؛ کانفیگ کپی شد")
 }
 private fun saveToDownloads(name:String,bytes:ByteArray){
  val values=ContentValues().apply{put(MediaStore.Downloads.DISPLAY_NAME,name);put(MediaStore.Downloads.MIME_TYPE,mimeFor(name));if(Build.VERSION.SDK_INT>=29)put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/CipherConf")}
  val uri=if(Build.VERSION.SDK_INT>=29)contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values) else null
  val out:OutputStream=if(uri!=null)contentResolver.openOutputStream(uri)!! else FileOutputStream(File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),name).apply{parentFile?.mkdirs()})
  out.use{it.write(bytes)}
 }
 private fun downloadBatch(items:List<Triple<String,String,String>>,title:String){
  if(items.isEmpty()){toast("مدیایی برای دانلود نیست");return}
  val dlg=glassDialog(title,"۰ از ${items.size}",showProgress=true)
  exec.execute{
   var done=0;var ok=0
   items.forEach{(url,name,ext)->
    try{
     client().newCall(Request.Builder().url(url).build()).execute().use{r->
      if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
      saveToDownloads(safeFileName(name,"batch",ext),r.body?.bytes()?:throw IOException("بدون داده"));ok++
     }
    }catch(e:Exception){}
    done++;val d=done;val o=ok
    main.post{dlg.update(d,items.size,"$d از ${items.size} • $o موفق")}
   }
   main.post{dlg.dismiss();toast("$ok از ${items.size} فایل در Downloads/CipherConf ذخیره شد")}
  }
 }
 private fun postMediaItems(p:Post):List<Triple<String,String,String>>{
  val items=mutableListOf<Triple<String,String,String>>()
  p.photos.forEachIndexed{i,u->items.add(Triple(proxied(u),"cipherconf-${p.id}-${i+1}.jpg","jpg"))}
  p.videos.forEachIndexed{i,u->items.add(Triple(proxied(u),"cipherconf-${p.id}-video${i+1}.mp4","mp4"))}
  if(currentChannel.equals("CipherConf",true))p.docs.forEach{d->items.add(Triple("https://$workerHost/doc?mid=${d.msgId}&name="+URLEncoder.encode(d.name,"UTF-8"),d.name,d.name.substringAfterLast(".","bin")))}
  return items
 }
 private fun searchAllChannels(q:String){
  if(q.isBlank()){toast("متن جستجو را بنویس");return}
  val dlg=glassDialog("جستجو در همه کانال‌ها","در حال جستجو در ${channels.size} کانال…",showProgress=true)
  exec.execute{
   val found=mutableListOf<Triple<String,Post,String>>();var done=0
   channels.toList().forEach{ch->
    try{client().newCall(Request.Builder().url("https://$workerHost/feed?channel=$ch").header("User-Agent","Mozilla/5.0 (Linux; Android 14)").build()).execute().use{r->
     if(r.isSuccessful)parsePosts(r.body?.string()?:"",ch).filter{it.text.contains(q,true)}.forEach{found.add(Triple(ch,it,q))}
    }}catch(e:Exception){}
    done++;val d=done;main.post{dlg.update(d,channels.size,"$d از ${channels.size} کانال بررسی شد")}
   }
   globalResults=found
   main.post{dlg.dismiss();toast("${found.size} نتیجه پیدا شد");render()}
  }
 }
 private fun exportBackup(){
  val i=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="application/json";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"cipherconf-backup.json")}
  startActivityForResult(i,91)
 }
 private fun importBackup(){
  val i=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="application/json";addCategory(Intent.CATEGORY_OPENABLE)}
  startActivityForResult(i,92)
 }
 private fun backupJson():String{
  val o=JSONObject()
  o.put("channels",JSONArray(channels));o.put("currentChannel",currentChannel)
  o.put("resolvers",JSONArray(resolvers));o.put("selected",selected?:"")
  o.put("favorites",JSONArray(favSet().toList()));o.put("favData",prefs.getString("favData","{}"))
  o.put("autoFastest",prefs.getBoolean("autoFastest",true));o.put("notifyEnabled",prefs.getBoolean("notifyEnabled",true))
  o.put("lightMode",lightMode);o.put("accentIdx",accentIdx)
  o.put("dnsHistory",prefs.getString("dnsHistory","{}"))
  return o.toString(2)
 }
 private fun restoreBackup(text:String){
  val o=JSONObject(text)
  o.optJSONArray("channels")?.let{a->channels=(0 until a.length()).map{a.getString(it)}.toMutableList()}
  if(!channels.any{it.equals("CipherConf",true)})channels.add(0,"CipherConf")
  currentChannel=o.optString("currentChannel","CipherConf")
  o.optJSONArray("resolvers")?.let{a->resolvers=(0 until a.length()).map{a.getString(it)}.toMutableList()}
  selected=o.optString("selected").ifEmpty{null}
  val favs=mutableSetOf<String>();o.optJSONArray("favorites")?.let{a->for(i in 0 until a.length())favs.add(a.getString(i))}
  lightMode=o.optBoolean("lightMode",false);accentIdx=o.optInt("accentIdx",0)
  prefs.edit().putStringSet("favorites",favs).putString("favData",o.optString("favData","{}"))
   .putBoolean("autoFastest",o.optBoolean("autoFastest",true)).putBoolean("notifyEnabled",o.optBoolean("notifyEnabled",true))
   .putBoolean("lightMode",lightMode).putInt("accentIdx",accentIdx).putString("dnsHistory",o.optString("dnsHistory","{}"))
   .putString("selected",selected).apply()
  saveChannels();saveResolvers();loadCache()
 }
 private fun renderPosts(){
  val headRow=row()
  headRow.addView(tv("پست‌های @$currentChannel",17f,Color.WHITE,true).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
  headRow.addView(tv("@$currentChannel",13f,Color.parseColor("#7DD3FC"),true).apply{background=bg(Color.parseColor("#0D2148"),12,Color.parseColor("#24508F"));setPadding(dp(12),dp(6),dp(12),dp(6));textDirection=View.TEXT_DIRECTION_LTR;isClickable=true;setOnClickListener{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://t.me/$currentChannel")))}})
  content.addView(headRow);content.addView(spacer(8))
  val search=EditText(this).apply{hint="جستجو در پست‌ها…";setText(query);setTextColor(Color.WHITE);setHintTextColor(Color.parseColor("#7C93B8"));background=bg(Color.parseColor("#0A1F42"),14,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(8),dp(12),dp(8));maxLines=1;layoutParams=LinearLayout.LayoutParams(0,dp(42),1f)}
  searchInput=search
  val searchRow=row();searchRow.addView(search)
  searchRow.addView(btn("پاک"){query="";search.setText("")}.apply{layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(6),0,0,0)}})
  search.addTextChangedListener(object:TextWatcher{override fun afterTextChanged(s:Editable?){query=s?.toString()?:"";renderPostList()};override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){};override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}})
  content.addView(searchRow);content.addView(spacer(6))
  val r=row();r.addView(btn("به‌روزرسانی پست‌ها",true){startFlow()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
  r.addView(btn("@$currentChannel"){startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://t.me/$currentChannel")))}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,0,0)}})
  content.addView(r);content.addView(spacer(8))
  if(offline)content.addView(tv("آفلاین — پست‌های ذخیره‌شده",12f,Color.parseColor("#FACC15"),true).apply{background=bg(Color.parseColor("#3A2E08"),12);setPadding(dp(10),dp(5),dp(10),dp(5))})
  val chips=row()
  listOf("all" to "همه","config" to "کانفیگ","photo" to "عکس","file" to "فایل","unread" to "نخوانده","fav" to "علاقه‌مندی‌ها").forEach{(k,label)->
   val active=if(k=="fav")showFavorites else (!showFavorites&&postFilter==k)
   chips.addView(btn(label,active){if(k=="fav"){showFavorites=true}else{showFavorites=false;postFilter=k};render()}.apply{textSize=12f;minHeight=dp(34);layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),0,dp(2),0)}})
  }
  content.addView(chips);content.addView(spacer(8))
  renderPostList()
 }
 private fun renderPostList(){
  // remove old post cards (keep search+buttons = first 4 views)
  val keep=if(offline)9 else 8
  while(content.childCount>keep)content.removeViewAt(content.childCount-1)
  val base=if(showFavorites)favoritePosts() else posts
  val list=base.filter{(query.isBlank()||it.text.contains(query,true))&&when(postFilter){"config"->configs(it.text).isNotEmpty();"photo"->it.photos.isNotEmpty();"file"->it.docs.isNotEmpty()||it.videos.isNotEmpty();"unread"->!isRead(it);else->true}}
  if(!showFavorites&&posts.isNotEmpty()){
   val hc=card();hc.addView(tv("کانفیگ‌های سالم امروز",15f,Color.WHITE,true));hc.addView(spacer(4))
   hc.addView(tv(if(healthyToday.isEmpty())"کانفیگ‌های پست‌های امروز را بررسی کن تا سالم‌ها اینجا بیایند." else "${healthyToday.size} کانفیگ سالم پیدا شده است.",12f,subInk()));hc.addView(spacer(6))
   hc.addView(btn("بررسی کانفیگ‌های امروز",true){scanHealthyToday()})
   healthyToday.take(10).forEach{(cfg,res)->
    hc.addView(spacer(6));val hr=row()
    val hb=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
    hb.addView(tv(cfg,11f,Color.parseColor("#BAE6FD")).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.MIDDLE;textDirection=View.TEXT_DIRECTION_LTR})
    hb.addView(tv(res,12f,Color.parseColor("#4ADE80"),true));hr.addView(hb)
    hr.addView(btn("کپی"){copyText(cfg,"config")}.apply{textSize=12f;minHeight=dp(32)})
    hr.addView(btn("ایمپورت",true){importConfig(cfg)}.apply{textSize=12f;minHeight=dp(32);layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(6),0,0,0)}})
    hc.addView(hr)
   }
   if(healthyToday.isNotEmpty()){hc.addView(spacer(6));hc.addView(btn("کپی همه کانفیگ‌های سالم"){copyText(healthyToday.joinToString("\n"){it.first},"configs")})}
   content.addView(hc)
  }
  if(list.isEmpty()){content.addView(tv(if(posts.isEmpty())"هنوز پستی لود نشده؛ اول DNS بررسی می‌شود." else "نتیجه‌ای پیدا نشد.",14f,Color.parseColor("#A9C2E8")));return}
  list.forEach{p->
   val c=card()
   c.addView(tv("@$currentChannel  •  پست ${p.id}"+if(isRead(p))"  •  خوانده‌شده" else "  •  ● خوانده‌نشده",13f,if(isRead(p))Color.parseColor("#7DD3FC") else Color.parseColor("#FACC15"),true))
   c.addView(tv(listOf(p.date,if(p.views.isNotEmpty())"بازدید ${p.views}" else "").filter{it.isNotEmpty()}.joinToString("  •  "),12f,Color.parseColor("#8FA8CC")))
   if(p.text.isNotEmpty()){c.addView(spacer(6));c.addView(tv(p.text,15f))}
   val cfgs=configs(p.text)
   if(cfgs.isNotEmpty()){
    c.addView(spacer(8))
    val box=tv(cfgs.joinToString("\n\n"),12f,Color.parseColor("#BAE6FD"));box.background=bg(Color.parseColor("#071633"),12,Color.parseColor("#164E7A"));box.setPadding(dp(10),dp(10),dp(10),dp(10));box.textDirection=View.TEXT_DIRECTION_LTR;c.addView(box)
   }
   if(p.photos.isNotEmpty()){
    c.addView(spacer(8))
    if(p.photos.size>1)c.addView(tv("آلبوم: ${p.photos.size} عکس",13f,Color.parseColor("#7DD3FC"),true))
    p.photos.chunked(2).forEach{pair->
     val gr=row()
     pair.forEach{url->
      val cell=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))}}
      val img=ImageView(this).apply{layoutParams=LinearLayout.LayoutParams(-1,dp(if(p.photos.size==1)200 else 130));scaleType=ImageView.ScaleType.CENTER_CROP;background=bg(Color.parseColor("#071633"),14)}
      val downloaded=prefs.getStringSet("photoDl",emptySet())?.contains(url)==true
      val frame=FrameLayout(this)
      frame.addView(img)
      val chip=tv(if(downloaded)"دانلود شده" else "برای دانلود بزن",11f,Color.WHITE,true).apply{background=bg(Color.parseColor("#CC0B2A5E"),10);setPadding(dp(8),dp(3),dp(8),dp(3));layoutParams=FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply{setMargins(0,0,0,dp(8))}}
      frame.addView(chip)
      cell.addView(frame)
      loadImage(proxied(url),img,blur=!downloaded)
      frame.isClickable=true
      frame.setOnClickListener{
       if(prefs.getStringSet("photoDl",emptySet())?.contains(url)==true){loadImage(proxied(url),img,blur=false);toast("عکس قبلاً دانلود شده")}
       else downloadPhoto(url,p.id,img,chip)
      }
      cell.addView(btn("دانلود عکس"){downloadPhoto(url,p.id,img,chip)}.apply{textSize=12f;minHeight=dp(32)})
      gr.addView(cell)
     }
     if(pair.size==1&&p.photos.size>1)gr.addView(View(this).apply{layoutParams=LinearLayout.LayoutParams(0,1,1f)})
     c.addView(gr)
    }
   }
   p.videos.forEachIndexed{i,url->
    c.addView(spacer(8))
    val vr=row();vr.addView(tv("ویدیو ${if(p.videos.size>1)(i+1).toString() else ""}".trim(),14f,Color.parseColor("#7DD3FC"),true).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
    vr.addView(btn("دانلود ویدیو",true){downloadMedia(proxied(url),p.id,"mp4")});c.addView(vr)
   }
   p.docs.forEach{d->
    c.addView(spacer(8))
    val fr=row().apply{background=bg(Color.parseColor("#071633"),14,Color.parseColor("#164E7A"));setPadding(dp(12),dp(10),dp(12),dp(10))}
    fr.addView(icon(R.drawable.ic_file,26,Color.parseColor("#38BDF8")))
    val fb=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(10),0,dp(8),0)}}
    fb.addView(tv(d.name,15f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.MIDDLE;textDirection=View.TEXT_DIRECTION_LTR})
    fb.addView(tv(listOf(d.size,d.name.substringAfterLast(".","").uppercase()).filter{it.isNotEmpty()}.joinToString("  •  "),12f,Color.parseColor("#8FA8CC")))
    fr.addView(fb)
    fr.addView(btn("دانلود",true){downloadDoc(d)}.apply{textSize=13f;minHeight=dp(34)})
    c.addView(fr)
   }
   c.addView(spacer(10))
   val actions=row()
   if(cfgs.isNotEmpty())actions.addView(btn(if(cfgs.size>1)"کپی همه کانفیگ‌ها" else "کپی کانفیگ",true){copyText(cfgs.joinToString("\n"),"config")}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
   val isFav=favSet().contains(favKey(currentChannel,p.id))
   actions.addView(btn(if(isFav)"★ ذخیره‌شده" else "☆ ذخیره",isFav){toggleFavorite(p)}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,0,0)}})
   actions.addView(btn("اشتراک"){shareText(p.text+"\nhttps://t.me/$currentChannel/${p.id}")}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,0,0)}})
   c.addView(actions);c.addView(spacer(6));val a3=row()
   a3.addView(btn(if(isRead(p))"نخواندم" else "خواندم"){toggleRead(p)}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
   a3.addView(btn("اشتراک تصویری",true){sharePostImage(p)}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,0,0)}})
   c.addView(a3)
   if(cfgs.isNotEmpty()){
    val resLines=cfgs.mapIndexed{i,cfg->"کانفیگ ${i+1}: ${configResults[cfg]?:"بررسی نشده"}"}
    if(cfgs.any{configResults.containsKey(it)}){c.addView(spacer(6));c.addView(tv(resLines.joinToString("\n"),13f,Color.parseColor("#7DD3FC"),true))}
    c.addView(spacer(8));val a2=row()
    a2.addView(btn("بررسی کانفیگ‌ها"){testConfigs(p)}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
    a2.addView(btn("وارد کردن به v2rayNG",true){importConfig(cfgs[0])}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,0,0)}})
    c.addView(a2)
   }
   val mediaItems=postMediaItems(p)
   if(mediaItems.size>1){c.addView(spacer(8));c.addView(btn("دانلود همه مدیای پست (${mediaItems.size})"){downloadBatch(mediaItems,"دانلود مدیای پست")})}
   content.addView(c)
  }
  if(!showFavorites&&posts.isNotEmpty()){content.addView(btn("پست‌های قدیمی‌تر"){loadOlder()});content.addView(spacer(8))}
  val txt=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=glass(intArrayOf(Color.parseColor("#E60D2148"),Color.parseColor("#E605122B")),20,Color.parseColor("#407DD3FC"));setPadding(dp(16),dp(14),dp(16),dp(14));layoutParams=LinearLayout.LayoutParams(-1,-2).apply{setMargins(0,dp(2),0,dp(12))}}
  val tr=row();tr.addView(icon(R.drawable.ic_file,24,Color.parseColor("#38BDF8")))
  val tb=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(10),0,dp(10),0)}}
  tb.addView(tv("ایمپورت سرور از فایل TXT",16f,Color.WHITE,true))
  tb.addView(tv("فایل txt را انتخاب کنید تا سرورها اضافه شوند",12f,Color.parseColor("#A9C2E8")))
  tr.addView(tb);tr.addView(btn("انتخاب فایل",true){pickTxt()});txt.addView(tr);content.addView(txt)
 }
 private fun blurBitmap(src:Bitmap):Bitmap{
  val w=max(8,src.width/24);val h=max(8,src.height/24)
  var small=Bitmap.createScaledBitmap(src,w,h,true)
  repeat(2){small=Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(small,max(4,w/2),max(4,h/2),true),w,h,true)}
  return small
 }
 private fun imgCacheFile(url:String)=File(cacheDir,"img_"+url.hashCode().toUInt().toString(16)+".bin")
 private fun decodeScaled(bytes:ByteArray,targetW:Int):Bitmap?{
  val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
  BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
  if(bounds.outWidth<=0)return null
  var sample=1;while(bounds.outWidth/(sample*2)>=targetW)sample*=2
  val opts=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.RGB_565}
  return BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
 }
 private fun showBitmap(img:ImageView,bmp:Bitmap,blur:Boolean){
  val out=if(blur)blurBitmap(bmp) else bmp
  main.post{
   img.setImageBitmap(out)
   val w=if(img.width>0)img.width else dp(320)
   if(bmp.width>0){val h=(w.toFloat()*bmp.height/bmp.width).toInt().coerceIn(dp(110),dp(340));img.layoutParams=img.layoutParams.apply{height=h}}
  }
 }
 private fun loadImage(url:String,img:ImageView,blur:Boolean=false){
  val key=url+"|"+blur
  imgMemCache.get(key)?.let{showBitmap(img,if(blur)it else it,false);return}
  exec.execute{try{
   val targetW=if(img.width>0)img.width else dp(340)
   val cf=imgCacheFile(url)
   var bytes:ByteArray?=if(cf.exists()&&cf.length()>0)cf.readBytes() else null
   if(bytes==null){
    client().newCall(Request.Builder().url(url).build()).execute().use{r->bytes=r.body?.bytes()}
    if(bytes!=null)try{cf.writeBytes(bytes!!)}catch(e:Exception){}
   }
   val bmp=bytes?.let{decodeScaled(it,targetW)}?:return@execute
   val out=if(blur)blurBitmap(bmp) else bmp
   imgMemCache.put(key,out)
   showBitmap(img,bmp,blur)
  }catch(e:Exception){}}
 }
 private fun downloadPhoto(origUrl:String,postId:String,img:ImageView,chip:TextView){
  downloadMedia(proxied(origUrl),postId,"jpg",onBytes={bytes->
   try{imgCacheFile(proxied(origUrl)).writeBytes(bytes)}catch(e:Exception){}
   val bmp=decodeScaled(bytes,if(img.width>0)img.width else dp(340))
   if(bmp!=null){imgMemCache.put(proxied(origUrl)+"|false",bmp);showBitmap(img,bmp,false)}
  },onDone={
   val set=(prefs.getStringSet("photoDl",emptySet())?:emptySet()).toMutableSet();set.add(origUrl);prefs.edit().putStringSet("photoDl",set).apply()
   chip.text="دانلود شده"
  })
 }
 private fun mimeFor(name:String):String=when(name.substringAfterLast(".","").lowercase()){
  "apk"->"application/vnd.android.package-archive"
  "txt"->"text/plain"
  "zip"->"application/zip"
  "mp4"->"video/mp4"
  "pdf"->"application/pdf"
  "jpg","jpeg"->"image/jpeg"
  "png"->"image/png"
  "webp"->"image/webp"
  "gif"->"image/gif"
  "mp3"->"audio/mpeg"
  "ogg"->"audio/ogg"
  else->"application/octet-stream"
 }
 private fun safeFileName(raw:String,postId:String,ext:String):String{
  var name=raw.substringAfterLast("/").substringBefore("?").trim().replace(Regex("[\\\\/:*?\"<>|]"),"_")
  if(name.isBlank())name="cipherconf-$postId.$ext"
  if(!name.contains("."))name="$name.$ext"
  return name
 }
 private fun downloadMedia(url:String,postId:String,ext:String,forcedName:String?=null,fallbackUrl:String?=null,onBytes:((ByteArray)->Unit)?=null,onDone:(()->Unit)?=null){
  val name=safeFileName(forcedName?:"cipherconf-$postId.$ext",postId,ext)
  val dlg=glassDialog("دانلود رسانه",name,showProgress=true)
  exec.execute{
   try{
    client().newCall(Request.Builder().url(url).build()).execute().use{r->
     if(!r.isSuccessful)throw IOException("HTTP ${r.code}")
     val body=r.body?:throw IOException("بدون داده");val total=body.contentLength()
     val values=ContentValues().apply{put(MediaStore.Downloads.DISPLAY_NAME,name);put(MediaStore.Downloads.MIME_TYPE,mimeFor(name));if(Build.VERSION.SDK_INT>=29)put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/CipherConf")}
     val uri=if(Build.VERSION.SDK_INT>=29)contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values) else null
     val out:OutputStream=if(uri!=null)contentResolver.openOutputStream(uri)!! else FileOutputStream(File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),name).apply{parentFile?.mkdirs()})
     val tee=if(onBytes!=null)ByteArrayOutputStream() else null
     out.use{o->val buf=ByteArray(32768);var done=0L;val input=body.byteStream();while(true){val n=input.read(buf);if(n<0)break;o.write(buf,0,n);tee?.write(buf,0,n);done+=n;if(total>0)main.post{dlg.update(done.toInt(),total.toInt())}}}
     if(tee!=null)onBytes?.invoke(tee.toByteArray())
    }
    main.post{dlg.dismiss();toast("در Downloads/CipherConf ذخیره شد");onDone?.invoke()}
   }catch(e:Exception){main.post{dlg.dismiss();if(fallbackUrl!=null){toast("دانلود مستقیم نشد؛ در تلگرام باز می‌شود");try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(fallbackUrl)))}catch(_:Exception){}}else toast("دانلود نشد: ${e.message}")}}}
 }
 private fun downloadDoc(d:DocFile){
  if(!currentChannel.equals("CipherConf",true)){
   toast("دانلود مستقیم سند فقط برای CipherConf است؛ در تلگرام باز می‌شود")
   try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(d.url)))}catch(e:Exception){toast("باز نشد")}
   return
  }
  val url="https://$workerHost/doc?mid=${d.msgId}&name="+URLEncoder.encode(d.name,"UTF-8")
  downloadMedia(url,d.msgId,d.name.substringAfterLast(".","bin"),d.name,d.url)
 }
 private fun saveChannels(){prefs.edit().putString("channelsList",JSONArray(channels).toString()).putString("currentChannel",currentChannel).apply()}
 private fun openChannel(ch:String){
  currentChannel=ch;saveChannels();posts=emptyList();loadCache();tab="posts";render()
  setStatus("در حال لود پست‌های @$ch…",false)
  exec.execute{loadPosts()}
 }
 private fun notifList():MutableList<String>{try{val a=JSONArray(prefs.getString("notifs","[]"));return (0 until a.length()).map{a.getString(it)}.toMutableList()}catch(e:Exception){return mutableListOf()}}
 private fun saveNotifs(l:List<String>){prefs.edit().putString("notifs",JSONArray(l).toString()).apply();main.post{updateBellBadge()}}
 private fun updateBellBadge(){val n=notifList().size;bellBadge?.let{it.text=n.toString();it.visibility=if(n>0)View.VISIBLE else View.GONE}}
 private fun markSeen(ch:String,postsList:List<Post>){
  val maxId=postsList.mapNotNull{it.id.toLongOrNull()}.maxOrNull()?:return
  prefs.edit().putLong("lastSeen_"+ch.lowercase(),maxId).apply()
  saveNotifs(notifList().filter{!it.startsWith(ch+"|")})
 }
 private fun checkNewPosts(manual:Boolean=false){
  if(!prefs.getBoolean("notifyEnabled",true)&&!manual)return
  exec.execute{
   var found=0
   val notifs=notifList()
   for(ch in channels.toList()){
    if(ch.equals(currentChannel,true)&&posts.isNotEmpty()){markSeen(ch,posts);continue}
    try{
     val url="https://$workerHost/feed?channel=$ch"
     client().newCall(Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 14)").build()).execute().use{r->
      if(!r.isSuccessful)return@use
      val parsed=parsePosts(r.body?.string()?:"",ch)
      val maxId=parsed.mapNotNull{it.id.toLongOrNull()}.maxOrNull()?:return@use
      val seen=prefs.getLong("lastSeen_"+ch.lowercase(),0L)
      if(seen==0L){prefs.edit().putLong("lastSeen_"+ch.lowercase(),maxId).apply()}
      else if(maxId>seen){
       val fresh=parsed.filter{(it.id.toLongOrNull()?:0)>seen}
       fresh.forEach{fp->val entry=ch+"|"+fp.id+"|"+fp.text.replace("\n"," ").take(80);if(!notifs.contains(entry)){notifs.add(0,entry);found++}}
      }
     }
    }catch(e:Exception){}
   }
   saveNotifs(notifs.take(50))
   if(manual)main.post{toast(if(found>0)"$found پست جدید پیدا شد" else "پست جدیدی نیست");if(tab=="notifications")render()}
  }
 }
 private fun renderNotifications(){
  content.addView(tv("اعلان‌ها",17f,Color.WHITE,true));content.addView(spacer(4))
  content.addView(tv("پست جدید کانال‌های ذخیره‌شده اینجا نشان داده می‌شود و روی زنگوله بج می‌خورد.",12f,Color.parseColor("#A9C2E8")));content.addView(spacer(8))
  val c=card()
  val toggle=CheckBox(this).apply{text="بررسی خودکار پست‌های جدید";setTextColor(Color.WHITE);textSize=14f;isChecked=prefs.getBoolean("notifyEnabled",true);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("notifyEnabled",v).apply();if(v)checkNewPosts(true)}}
  c.addView(toggle);c.addView(spacer(6))
  val br=row()
  br.addView(btn("بررسی الان",true){toast("در حال بررسی…");checkNewPosts(true)}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
  br.addView(btn("پاک کردن همه"){saveNotifs(emptyList());render()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(6),0,0,0)}})
  c.addView(br);content.addView(c)
  val list=notifList()
  if(list.isEmpty())content.addView(tv("اعلان جدیدی نیست.",13f,Color.parseColor("#A9C2E8")))
  list.forEach{entry->
   val parts=entry.split("|",limit=3);val ch=parts.getOrElse(0){""};val pid=parts.getOrElse(1){""};val txt=parts.getOrElse(2){""}
   val nc=card().apply{isClickable=true;setOnClickListener{openChannel(ch)}}
   nc.addView(tv("پست جدید در @$ch  •  $pid",14f,Color.parseColor("#7DD3FC"),true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
   if(txt.isNotEmpty())nc.addView(tv(txt,13f,Color.parseColor("#C7D8F5")).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END})
   content.addView(nc)
  }
 }
 private fun renderChannels(){
  content.addView(tv("کانال‌ها",17f,Color.WHITE,true));content.addView(spacer(4))
  content.addView(tv("آیدی کانال عمومی را اضافه کن؛ روی کانال بزن تا پست‌هایش بیاید.",12f,Color.parseColor("#A9C2E8")).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END});content.addView(spacer(8))
  val gsRow=row()
  val gsInput=EditText(this).apply{hint="جستجو در همه کانال‌ها…";setText(globalQuery);setTextColor(ink());setHintTextColor(Color.parseColor("#7C93B8"));background=bg(if(lightMode)Color.WHITE else Color.parseColor("#0A1F42"),14,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(8),dp(12),dp(8));maxLines=1;layoutParams=LinearLayout.LayoutParams(0,dp(42),1f)}
  gsRow.addView(gsInput)
  gsRow.addView(btn("جستجو",true){globalQuery=gsInput.text.toString().trim();searchAllChannels(globalQuery)}.apply{layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(8),0,0,0)}})
  content.addView(gsRow);content.addView(spacer(8))
  globalResults.forEach{(ch,fp,_)->
   val gc=card().apply{isClickable=true;setOnClickListener{openChannel(ch)}}
   gc.addView(tv("@$ch  •  پست ${fp.id}",13f,Color.parseColor("#7DD3FC"),true))
   gc.addView(tv(fp.text,13f).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END})
   content.addView(gc)
  }
  val addRow=row()
  val input=EditText(this).apply{hint="@username";setTextColor(Color.WHITE);setHintTextColor(Color.parseColor("#7C93B8"));background=bg(Color.parseColor("#0A1F42"),14,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(8),dp(12),dp(8));maxLines=1;layoutParams=LinearLayout.LayoutParams(0,dp(42),1f);textDirection=View.TEXT_DIRECTION_LTR}
  addRow.addView(input)
  addRow.addView(btn("افزودن کانال",true){
   var v=input.text.toString().trim()
   v=v.removePrefix("https://t.me/").removePrefix("http://t.me/").removePrefix("t.me/").removePrefix("@").substringBefore("/").substringBefore("?")
   if(!v.matches(Regex("[A-Za-z][A-Za-z0-9_]{4,31}")))toast("آیدی کانال معتبر نیست")
   else if(channels.any{it.equals(v,true)})toast("این کانال قبلاً هست")
   else{channels.add(v);saveChannels();toast("@$v اضافه شد");openChannel(v)}
  }.apply{layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(8),0,0,0)}})
  content.addView(addRow);content.addView(spacer(8))
  channels.forEachIndexed{idx,ch->
   val isDefault=ch.equals("CipherConf",true);val active=ch.equals(currentChannel,true)
   val c=card().apply{setPadding(dp(10),dp(7),dp(10),dp(7));isClickable=true;setOnClickListener{openChannel(ch)};layoutParams=LinearLayout.LayoutParams(-1,-2).apply{setMargins(0,0,0,dp(7))}}
   val r=row()
   r.addView(icon(R.drawable.ic_channels,18,Color.parseColor("#38BDF8")))
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,dp(6),0)}}
   box.addView(tv("@$ch",15f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;textDirection=View.TEXT_DIRECTION_LTR;gravity=Gravity.START})
   box.addView(tv(when{isDefault&&active->"پیش‌فرض  •  فعال";isDefault->"کانال پیش‌فرض";active->"فعال";else->"مشاهده پست‌ها"},11f,Color.parseColor("#8FA8CC")).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
   r.addView(box)
   r.addView(btn(if(active)"فعال" else "مشاهده",active){openChannel(ch)}.apply{textSize=12f;minWidth=0;minimumWidth=0;minHeight=dp(32);minimumHeight=dp(32);setPadding(dp(8),0,dp(8),0);layoutParams=LinearLayout.LayoutParams(dp(72),dp(32))})
   c.addView(r)
   val r2=row().apply{setPadding(0,dp(4),0,0)}
   val autoChans=prefs.getStringSet("autoSaveChannels",emptySet())?:emptySet()
   val autoCb=CheckBox(this).apply{text="ذخیره خودکار عکس";setTextColor(ink());textSize=11f;isChecked=autoChans.any{it.equals(ch,true)};minHeight=dp(30);setPadding(dp(2),0,dp(2),0);layoutParams=LinearLayout.LayoutParams(0,dp(30),1f)
    setOnCheckedChangeListener{_,v->val set=(prefs.getStringSet("autoSaveChannels",emptySet())?:emptySet()).toMutableSet();if(v)set.add(ch) else set.removeAll{it.equals(ch,true)};prefs.edit().putStringSet("autoSaveChannels",set).apply();toast(if(v)"ذخیره خودکار عکس @$ch روشن شد" else "خاموش شد")}}
   r2.addView(autoCb)
   if(!isDefault){
    r2.addView(btn("↑"){if(idx>1){val t=channels[idx-1];channels[idx-1]=channels[idx];channels[idx]=t;saveChannels();render()}}.apply{textSize=13f;minWidth=0;minimumWidth=0;minHeight=dp(30);minimumHeight=dp(30);setPadding(0,0,0,0);layoutParams=LinearLayout.LayoutParams(dp(38),dp(30)).apply{setMargins(dp(4),0,0,0)}})
    r2.addView(btn("↓"){if(idx<channels.size-1){val t=channels[idx+1];channels[idx+1]=channels[idx];channels[idx]=t;saveChannels();render()}}.apply{textSize=13f;minWidth=0;minimumWidth=0;minHeight=dp(30);minimumHeight=dp(30);setPadding(0,0,0,0);layoutParams=LinearLayout.LayoutParams(dp(38),dp(30)).apply{setMargins(dp(4),0,0,0)}})
    r2.addView(btn("حذف"){channels.remove(ch);if(currentChannel.equals(ch,true))currentChannel="CipherConf";saveChannels();render();toast("حذف شد")}.apply{textSize=12f;minWidth=0;minimumWidth=0;minHeight=dp(30);minimumHeight=dp(30);setPadding(dp(6),0,dp(6),0);layoutParams=LinearLayout.LayoutParams(dp(54),dp(30)).apply{setMargins(dp(4),0,0,0)}})
   }
   c.addView(r2);content.addView(c)
  }
 }
 // ---------- DNS tab ----------
 private fun saveResolvers(){prefs.edit().putStringSet("resolvers",resolvers.toSet()).apply()}
 private fun readyLists()=listOf(1 to 1580,2 to 1581,3 to 1582,4 to 1583,5 to 1584,6 to 1585)
 private fun fetchText(url:String):String{
  for(entry in listOf(selected,null)){
   try{client(entry).newCall(Request.Builder().url(url).build()).execute().use{r->if(r.isSuccessful)return r.body?.string()?:""}}catch(e:Exception){}
  }
  throw IOException("دانلود لیست نشد")
 }
 private fun applyReady(parts:List<Int>){
  val dlg=glassDialog("اعمال لیست DNS","در حال دریافت…",showProgress=true)
  exec.execute{
   var addedTotal=0;var validTotal=0;var done=0
   try{
    val existing=resolvers.toHashSet()
    for(n in parts){
     val mid=1579+n
     val text=fetchText("https://$workerHost/doc?mid=$mid&name=part_$n.txt")
     val valid=text.lines().map{it.trim().trim(',',';')}.filter{validEntry(it)}.distinct()
     validTotal+=valid.size
     val added=valid.filter{existing.add(it)}
     resolvers.addAll(added);addedTotal+=added.size;done++
     val applied=(prefs.getStringSet("appliedLists",emptySet())?:emptySet()).toMutableSet();applied.add(n.toString())
     prefs.edit().putStringSet("appliedLists",applied).apply()
     main.post{dlg.update(done,parts.size,"part_$n.txt اعمال شد؛ تا اینجا $addedTotal سرور جدید")}
    }
    saveResolvers()
    main.post{dlg.dismiss();toast("$addedTotal DNS جدید اضافه شد؛ مجموع سرورها ${resolvers.size}");render()}
   }catch(e:Exception){saveResolvers();main.post{dlg.dismiss();toast("اعمال کامل نشد: ${e.message}؛ $addedTotal سرور اضافه شده بود");render()}}
  }
 }
 private fun testAllResolvers(){
  testCancelled=false
  val all=resolvers.toList()
  val dlg=glassDialog("بررسی همه سرورها","۰ از ${all.size}",showProgress=true,cancelable=true,secondaryText="لغو",secondary={testCancelled=true})
  exec.execute{
   val pool=Executors.newFixedThreadPool(96)
   val found=mutableListOf<ResolverResult>();var done=0
   try{
    for(batch in all.chunked(96)){
     if(testCancelled)break
     val futs=batch.map{e->pool.submit<ResolverResult>{testResolver(e)}}
     for(f in futs){try{val r=f.get(5,TimeUnit.SECONDS);if(r.latency!=null)found.add(r)}catch(e:Exception){};done++}
     val d=done;val fnd=found.size
     main.post{dlg.update(d,all.size,"$d از ${all.size} بررسی شد؛ $fnd سرور پاسخ داد")}
    }
   }finally{pool.shutdownNow()}
   val sorted=found.sortedBy{it.latency}
   results=(results+sorted.associateBy{it.entry}).entries.sortedBy{it.value.latency?:Long.MAX_VALUE}.take(200).associate{it.key to it.value}
   if(sorted.isNotEmpty()){
    prefs.edit().putString("topResolvers",sorted.take(24).joinToString(","){it.entry}).apply()
    if(prefs.getBoolean("autoFastest",true)){selected=sorted[0].entry;selectedLatency=sorted[0].latency;prefs.edit().putString("selected",selected).apply()}
   }
   main.post{dlg.dismiss();toast(if(sorted.isEmpty())"هیچ سروری پاسخ نداد" else "سریع‌ترین: ${sorted[0].entry} با ${sorted[0].latency}ms");setStatus(if(selected!=null)"اتصال DNS متصل است" else "DNS وصل نشد",selected!=null);render()}
  }
 }
 private fun renderDns(){
  content.addView(tv("سرورهای DNS",17f,Color.WHITE,true));content.addView(spacer(4))
  content.addView(tv("مجموع ${resolvers.size} سرور؛ بررسی همه یا انتخاب دستی",13f,Color.parseColor("#A9C2E8")).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END});content.addView(spacer(10))
  // Ready lists
  val rc=card()
  rc.addView(tv("لیست‌های DNS آماده",15f,Color.WHITE,true))
  rc.addView(tv("شش فایل کانال؛ دانلود یا اعمال مستقیم داخل برنامه",12f,Color.parseColor("#A9C2E8")))
  rc.addView(spacer(6))
  val applied=prefs.getStringSet("appliedLists",emptySet())?:emptySet()
  readyLists().forEach{(n,mid)->
   val r=row()
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
   box.addView(tv("part_$n.txt",14f,Color.WHITE,true).apply{textDirection=View.TEXT_DIRECTION_LTR})
   box.addView(tv(if(applied.contains(n.toString()))"اعمال شده" else "حدود ۱۲۷۲ سرور",11f,if(applied.contains(n.toString()))Color.parseColor("#4ADE80") else Color.parseColor("#A9C2E8")))
   r.addView(box)
   r.addView(btn("دانلود"){downloadMedia("https://$workerHost/doc?mid=$mid&name=part_$n.txt",mid.toString(),"txt","part_$n.txt")}.apply{minHeight=dp(32);setPadding(dp(10),dp(2),dp(10),dp(2))})
   r.addView(btn("اعمال",true){applyReady(listOf(n))}.apply{minHeight=dp(32);setPadding(dp(10),dp(2),dp(10),dp(2));layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(6),0,0,0)}})
   rc.addView(r);rc.addView(spacer(6))
  }
  rc.addView(btn("اعمال همه (۷۶۲۹ سرور)",true){applyReady(listOf(1,2,3,4,5,6))})
  content.addView(rc)
  val hist=try{JSONObject(prefs.getString("dnsHistory","{}"))}catch(e:Exception){JSONObject()}
  if(hist.length()>0){
   val hc=card();hc.addView(tv("تاریخچه سریع‌ترین DNSها",15f,Color.WHITE,true));hc.addView(spacer(4))
   val chartData=hist.keys().asSequence().sorted().toList().takeLast(14).asSequence().map{day->val a=hist.optJSONArray(day);day.substring(5) to (a?.optJSONObject(0)?.optLong("latency",0)?:0L)}.toList()
   if(chartData.isNotEmpty()){hc.addView(DnsChartView(this,chartData,acc1(),subInk()).apply{layoutParams=LinearLayout.LayoutParams(-1,dp(120))});hc.addView(tv("نمودار تأخیر سریع‌ترین سرور هر روز (ms)",11f,subInk()));hc.addView(spacer(6))}
   hist.keys().asSequence().sortedDescending().take(7).forEach{day->
    val arr=hist.optJSONArray(day);val first=arr?.optJSONObject(0)
    if(first!=null)hc.addView(tv("$day  •  ${first.optString("entry")}  •  ${first.optLong("latency")}ms",12f,Color.parseColor("#A9C2E8")).apply{textDirection=View.TEXT_DIRECTION_LTR;maxLines=1;ellipsize=TextUtils.TruncateAt.END})
   }
   hc.addView(spacer(6))
   hc.addView(btn("اشتراک‌گذاری لیست DNSهای سریع",true){
    val fast=results.values.filter{it.latency!=null}.sortedBy{it.latency}.take(50).map{it.entry}
    val fromHist=hist.keys().asSequence().sortedDescending().flatMap{day->val a=hist.optJSONArray(day);(0 until (a?.length()?:0)).map{a!!.getJSONObject(it).optString("entry")}}.distinct().take(50).toList()
    val list=if(fast.isNotEmpty())fast else fromHist
    if(list.isEmpty())toast("هنوز سرور سریعی ثبت نشده") else shareText(list.joinToString("\n"))
   })
   content.addView(hc)
  }
  val r=row()
  r.addView(btn("بررسی همه (${resolvers.size})",true){testAllResolvers()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
  r.addView(btn("ایمپورت txt"){pickTxt()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,0,0)}})
  content.addView(r);content.addView(spacer(10))
  val addRow=row()
  val input=EditText(this).apply{hint="DNS جدید: 1.1.1.1";setTextColor(Color.WHITE);setHintTextColor(Color.parseColor("#7C93B8"));background=bg(Color.parseColor("#0A1F42"),14,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(8),dp(12),dp(8));maxLines=1;layoutParams=LinearLayout.LayoutParams(0,dp(42),1f);textDirection=View.TEXT_DIRECTION_LTR}
  addRow.addView(input)
  addRow.addView(btn("افزودن",true){val v=input.text.toString().trim();if(!validEntry(v))toast("DNS معتبر نیست")else if(resolvers.contains(v))toast("قبلاً هست")else{resolvers.add(v);saveResolvers();render();toast("اضافه شد")}}.apply{layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(8),0,0,0)}})
  content.addView(addRow);content.addView(spacer(10))
  val provChips=row()
  listOf("all" to "همه","Cloudflare" to "Cloudflare","Google" to "Google","Quad9" to "Quad9","AdGuard" to "AdGuard","OpenDNS" to "OpenDNS","ایرانی" to "ایرانی","سایر" to "سایر").forEach{(k,label)->
   provChips.addView(btn(label,dnsProvider==k){dnsProvider=k;render()}.apply{textSize=11f;minHeight=dp(32);setPadding(dp(6),dp(2),dp(6),dp(2));layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),0,dp(2),0)}})
  }
  content.addView(provChips);content.addView(spacer(8))
  val search=EditText(this).apply{hint="جستجوی سرور، شرکت یا کشور…";setText(dnsQuery);setTextColor(Color.WHITE);setHintTextColor(Color.parseColor("#7C93B8"));background=bg(Color.parseColor("#0A1F42"),14,Color.parseColor("#407DD3FC"));setPadding(dp(12),dp(8),dp(12),dp(8));maxLines=1;textDirection=View.TEXT_DIRECTION_LTR}
  search.addTextChangedListener(object:TextWatcher{override fun afterTextChanged(s:Editable?){val q=s?.toString()?:"";if(q!=dnsQuery){dnsQuery=q;render();searchInput?.let{it.requestFocus();it.setSelection(it.text.length)}}};override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){};override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}})
  searchInput=search
  content.addView(search);content.addView(spacer(8))
  val sorted=resolvers.sortedWith(compareBy({it!=selected},{results[it]?.latency?:Long.MAX_VALUE},{!defaults.contains(it)}))
  val filtered=sorted.filter{(dnsProvider=="all"||providerLabel(it).first==dnsProvider)&&(dnsQuery.isEmpty()||it.contains(dnsQuery,true)||providerLabel(it).first.contains(dnsQuery,true)||providerLabel(it).second.contains(dnsQuery))}
  content.addView(tv("نمایش ${min(100,filtered.size)} از ${filtered.size} سرور",12f,Color.parseColor("#A9C2E8")));content.addView(spacer(6))
  filtered.take(100).forEach{entry->
   val c=card().apply{setPadding(dp(12),dp(8),dp(12),dp(8))}
   val res=results[entry];val top=row()
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
   box.addView(tv(entry,14f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.MIDDLE;textDirection=View.TEXT_DIRECTION_LTR})
   val prov=providerLabel(entry)
   box.addView(tv("${prov.first}  •  ${prov.second}  •  "+when{entry==selected&&res?.latency!=null->"سرور فعال  •  ${res.latency}ms";res==null->"بررسی نشده";res.latency!=null->"${res.latency}ms";else->"پاسخ نداد"},12f,if(res?.latency!=null)Color.parseColor("#4ADE80") else Color.parseColor("#FCA5A5")))
   top.addView(box)
   top.addView(btn(if(entry==selected)"فعال" else "انتخاب",entry==selected){selected=entry;selectedLatency=results[entry]?.latency;prefs.edit().putString("selected",entry).putBoolean("autoFastest",false).apply();setStatus("در حال لود پست‌ها…",false);render();exec.execute{loadPosts()}}.apply{textSize=13f;minHeight=dp(34);setPadding(dp(12),dp(4),dp(12),dp(4))})
   top.addView(btn("حذف"){resolvers.remove(entry);if(selected==entry)selected=null;saveResolvers();render()}.apply{textSize=13f;minHeight=dp(34);setPadding(dp(12),dp(4),dp(12),dp(4));layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(6),0,0,0)}})
   c.addView(top);content.addView(c)
  }
 }
 private fun pickTxt(){val i=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="text/*";addCategory(Intent.CATEGORY_OPENABLE)};startActivityForResult(i,42)}
 @Deprecated("deprecated") override fun onActivityResult(req:Int,res:Int,data:Intent?){
  super.onActivityResult(req,res,data)
  if(req==91&&res==Activity.RESULT_OK){
   val uri=data?.data?:return
   exec.execute{try{contentResolver.openOutputStream(uri)?.use{it.write(backupJson().toByteArray())};main.post{toast("پشتیبان ذخیره شد")}}catch(e:Exception){main.post{toast("پشتیبان‌گیری نشد: ${e.message}")}}}
   return
  }
  if(req==92&&res==Activity.RESULT_OK){
   val uri=data?.data?:return
   exec.execute{try{val text=contentResolver.openInputStream(uri)?.bufferedReader()?.readText()?:"";main.post{try{restoreBackup(text);toast("پشتیبان بازیابی شد");recreate()}catch(e:Exception){toast("فایل پشتیبان معتبر نیست")}}}catch(e:Exception){main.post{toast("بازیابی نشد: ${e.message}")}}}
   return
  }
  if(req==42&&res==Activity.RESULT_OK){val uri=data?.data?:return
   exec.execute{try{
    val text=contentResolver.openInputStream(uri)?.bufferedReader()?.readText()?:""
    val lines=text.lines().map{it.trim().trim(',',';')}.filter{it.isNotEmpty()&&!it.startsWith("#")}
    val valid=lines.filter{validEntry(it)}.distinct()
    val added=valid.filter{!resolvers.contains(it)}
    resolvers.addAll(added);saveResolvers()
    main.post{toast("${added.size} DNS جدید اضافه شد؛ ${lines.size-valid.size} خط نامعتبر، ${valid.size-added.size} تکراری");tab="dns";render();startFlow()}
   }catch(e:Exception){main.post{toast("خواندن فایل نشد: ${e.message}")}}}
  }
 }
 // ---------- Downloads / Settings ----------
 private fun renderDownloads(){
  content.addView(tv("دانلودها",17f,Color.WHITE,true));content.addView(spacer(8))
  val files=mutableListOf<Pair<String,Uri>>()
  if(Build.VERSION.SDK_INT>=29){
   try{contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,arrayOf(MediaStore.Downloads._ID,MediaStore.Downloads.DISPLAY_NAME,MediaStore.Downloads.RELATIVE_PATH),null,null,MediaStore.Downloads.DATE_ADDED+" DESC")?.use{cur->
    while(cur.moveToNext()){val name=cur.getString(1)?:"";val path=cur.getString(2)?:"";if(path.contains("CipherConf"))files.add(name to ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cur.getLong(0)))}
   }}catch(e:Exception){}
  }
  if(files.isEmpty())content.addView(tv("هنوز دانلودی نیست. رسانه‌ها در Downloads/CipherConf ذخیره می‌شوند.",14f,Color.parseColor("#A9C2E8")))
  files.forEach{(name,uri)->val c=card();val r=row();r.addView(tv(name,15f).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f);textDirection=View.TEXT_DIRECTION_LTR});r.addView(btn("باز کردن",true){try{startActivity(Intent(Intent.ACTION_VIEW).apply{setDataAndType(uri,contentResolver.getType(uri)?:"*/*");addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)})}catch(e:Exception){toast("باز نشد")}});c.addView(r);content.addView(c)}
 }
 private fun renderSettings(){
  content.addView(tv("تنظیمات",17f,Color.WHITE,true));content.addView(spacer(10))
  val c=card()
  val auto=CheckBox(this).apply{text="انتخاب خودکار سریع‌ترین DNS";setTextColor(Color.WHITE);textSize=15f;isChecked=prefs.getBoolean("autoFastest",true);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("autoFastest",v).apply()}}
  c.addView(auto);c.addView(spacer(10))
  c.addView(tv("فاصله بررسی پست جدید",14f,Color.WHITE,true));c.addView(spacer(6))
  val intRow=row();val curInt=prefs.getInt("notifyIntervalMin",60)
  listOf(15 to "۱۵ دقیقه",30 to "۳۰ دقیقه",60 to "۱ ساعت",180 to "۳ ساعت",360 to "۶ ساعت").forEach{(mins,label)->
   intRow.addView(btn(label,curInt==mins){prefs.edit().putInt("notifyIntervalMin",mins).apply();scheduleNotifications();toast("بررسی پست جدید هر $label");render()}.apply{textSize=11f;minHeight=dp(34);setPadding(dp(4),dp(2),dp(4),dp(2));layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),0,dp(2),0)}})
  }
  c.addView(intRow);c.addView(spacer(10))
  c.addView(tv("کانال شروع برنامه",14f,Color.WHITE,true));c.addView(spacer(6))
  val startCh=prefs.getString("startChannel","CipherConf")
  channels.forEach{ch->
   c.addView(btn("@$ch"+if(ch.equals(startCh,true))"  •  شروع" else "",ch.equals(startCh,true)){prefs.edit().putString("startChannel",ch).apply();toast("برنامه با @$ch شروع می‌شود");render()}.apply{textSize=13f;minHeight=dp(36)})
   c.addView(spacer(4))
  }
  c.addView(spacer(6))
  c.addView(btn("پاک کردن کش پست‌ها"){prefs.edit().apply{prefs.all.keys.filter{it.startsWith("postsCache")}.forEach{remove(it)}}.apply();posts=emptyList();toast("کش پاک شد")})
  c.addView(spacer(8))
  c.addView(btn("بازنشانی DNSهای پیش‌فرض"){resolvers=defaults.toMutableList();saveResolvers();render();startFlow()})
  content.addView(c)
  val tc=card()
  tc.addView(tv("ظاهر برنامه",15f,Color.WHITE,true));tc.addView(spacer(6))
  val themeToggle=CheckBox(this).apply{text="حالت روشن";setTextColor(ink());textSize=14f;isChecked=lightMode;setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("lightMode",v).apply();recreate()}}
  tc.addView(themeToggle);tc.addView(spacer(8))
  tc.addView(tv("رنگ برنامه",13f,subInk(),true));tc.addView(spacer(6))
  val accRow=row()
  accents().forEachIndexed{i,(a1,a2)->
   val dot=View(this).apply{background=gradBg(a1,a2,999);layoutParams=LinearLayout.LayoutParams(dp(38),dp(38)).apply{setMargins(dp(4),0,dp(4),0)};isClickable=true;pressFx(this);setOnClickListener{prefs.edit().putInt("accentIdx",i).apply();recreate()}}
   accRow.addView(dot)
  }
  tc.addView(accRow);tc.addView(spacer(10))
  val lockToggle=CheckBox(this).apply{text="قفل برنامه با اثر انگشت";setTextColor(ink());textSize=14f;isChecked=prefs.getBoolean("appLock",false)
   setOnCheckedChangeListener{_,v->
    if(v){authenticate{prefs.edit().putBoolean("appLock",true).apply();toast("قفل برنامه فعال شد")}}
    else prefs.edit().putBoolean("appLock",false).apply()
   }}
  tc.addView(lockToggle);tc.addView(spacer(10))
  val bkRow=row()
  bkRow.addView(btn("پشتیبان‌گیری",true){exportBackup()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
  bkRow.addView(btn("بازیابی پشتیبان"){importBackup()}.apply{layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(8),0,0,0)}})
  tc.addView(bkRow)
  content.addView(tc)
  val about=card();about.addView(tv("درباره برنامه CipherConf",16f,Color.WHITE,true));about.addView(spacer(6));about.addView(tv("نسخه 1.5.4",13f,Color.parseColor("#7DD3FC"),true));about.addView(spacer(6));about.addView(tv("برنامه CipherConf اول سریع‌ترین DNS را پیدا می‌کند، بعد پست‌های کانال را لود می‌کند؛ حتی وقتی اینترنت محدود یا قطع شده باشد.\n\n• نیازی به ورود به اکانت تلگرام نیست\n• کانال‌های دلخواه را اضافه کن و پست‌هایشان را ببین\n• عکس، ویدیو و فایل پست‌ها را دانلود کن\n• هزاران سرور DNS آماده داخل برنامه هست و می‌توانی فایل txt هم وارد کنی",14f,Color.parseColor("#C7D8F5")).apply{setLineSpacing(dp(3).toFloat(),1.15f)});content.addView(about)
  content.addView(spacer(14))
  val tgRow=row().apply{gravity=Gravity.CENTER;isClickable=true;isFocusable=true;setPadding(dp(8),dp(8),dp(8),dp(8));setOnClickListener{try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("tg://resolve?domain=CipherConf")))}catch(e:Exception){try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://t.me/CipherConf")))}catch(e2:Exception){toast("تلگرام باز نشد")}}}}
  tgRow.addView(icon(R.drawable.ic_telegram,24,Color.WHITE))
  tgRow.addView(tv("t.me/cipherconf",16f,Color.WHITE,true).apply{setPadding(dp(8),0,0,0);textDirection=View.TEXT_DIRECTION_LTR})
  content.addView(tgRow)
  content.addView(spacer(10))
  content.addView(btn("بررسی به‌روزرسانی برنامه",true){checkUpdate(true)})
 }
}


class DnsChartView(ctx:Context,private val data:List<Pair<String,Long>>,private val barColor:Int,private val labelColor:Int):View(ctx){
 private val barPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=barColor;style=Paint.Style.FILL}
 private val txtPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=labelColor;textSize=26f;textAlign=Paint.Align.CENTER}
 private val valPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=labelColor;textSize=24f;textAlign=Paint.Align.CENTER;isFakeBoldText=true}
 override fun onDraw(canvas:Canvas){
  super.onDraw(canvas)
  if(data.isEmpty())return
  val maxV=max(1L,data.maxOf{it.second}).toFloat()
  val slot=width.toFloat()/data.size
  val barW=min(slot*0.55f,64f)
  val topPad=34f;val bottomPad=36f
  val chartH=height-topPad-bottomPad
  data.forEachIndexed{i,(label,v)->
   val cx=slot*i+slot/2
   val h=max(6f,chartH*(v/maxV))
   val rect=RectF(cx-barW/2,height-bottomPad-h,cx+barW/2,height-bottomPad)
   canvas.drawRoundRect(rect,10f,10f,barPaint)
   canvas.drawText(v.toString(),cx,height-bottomPad-h-8f,valPaint)
   canvas.drawText(label,cx,height-8f,txtPaint)
  }
 }
}
