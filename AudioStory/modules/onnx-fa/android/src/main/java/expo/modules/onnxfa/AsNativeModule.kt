package expo.modules.onnxfa

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.app.NotificationManager
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.lang.ref.WeakReference
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.File
import java.io.FileInputStream

// خدمات أصلية للتطبيق: الشغل في الخلفية، التنزيل في Downloads، البطارية، وحماية الصفحة من القفل
class AsNativeModule : Module() {
  private fun ctx(): Context = appContext.reactContext ?: throw IllegalStateException("no context")

  // ── قناة مباشرة بين الصفحة والتطبيق ──
  // رسايل react-native-webview بتعدّي على طبقة العرض في React Native، والطبقة دي أندرويد بيوقّفها
  // أول ما التطبيق يطلع من قدامك ⇒ الشغل كان بيقف في الخلفية. القناة دي مابتعدّيش عليها خالص:
  //   الصفحة ← التطبيق: واجهة JavaScript (AsBridge.post) ⇒ حدث onWebMsg
  //   التطبيق ← الصفحة: evaluateJavascript على الخيط الرئيسي (شغال في الخلفية)
  private var web: WeakReference<WebView>? = null
  private val main = Handler(Looper.getMainLooper())
  inner class JsBridge {
    @JavascriptInterface
    fun post(msg: String) {
      try { sendEvent("onWebMsg", mapOf("data" to msg)) } catch (e: Exception) { }
    }
  }
  private fun findWeb(v: View): WebView? {
    if (v is WebView) return v
    if (v is ViewGroup) { for (i in 0 until v.childCount) { val w = findWeb(v.getChildAt(i)); if (w != null) return w } }
    return null
  }

  override fun definition() = ModuleDefinition {
    Name("AsNative")
    Events("onBgStop", "onWebMsg", "onPcmProgress")

    // ── الملفات الكبيرة: أندرويد بيفك الصوت لملف PCM خام (16kHz mono) والصفحة بتقرا منه اللي محتاجاه بس ──
    // فك الصوت في خيط لوحده: مايقفلش الطريق على باقي الأوامر (الرسايل للصفحة، الإشعار، …) وهو شغال
    AsyncFunction("pcmPrepare") { src: String, out: String, threads: Int, promise: Promise ->
      Thread {
        try {
          val r = PcmTools.decode(src, out, threads) { p, t -> try { sendEvent("onPcmProgress", mapOf("p" to p, "t" to t)) } catch (e: Exception) { } }
          promise.resolve(r)
        } catch (e: Throwable) {
          promise.reject("ERR_PCM", e.message ?: e.toString(), e)
        }
      }.start()
    }
    AsyncFunction("pcmRead") { path: String, start: Double, count: Int -> PcmTools.read(path, start, count) }
    AsyncFunction("pcmEnergy") { path: String, mean: Double, gain: Double, f0: Double, nf: Int -> PcmTools.energy(path, mean, gain, f0, nf) }
    AsyncFunction("pcmAppend") { path: String, b64: String, first: Boolean -> PcmTools.append(path, b64, first) }
    AsyncFunction("pcmSize") { path: String -> PcmTools.size(path) }
    AsyncFunction("pcmDelete") { path: String -> PcmTools.delete(path) }

    // بيتنادى على صفحة فاضية؛ بعدها التطبيق يحمّل الصفحة الحقيقية فتلاقي AsBridge جاهزة
    AsyncFunction("attachWeb") { promise: Promise ->
      val act = appContext.currentActivity
      if (act == null) promise.resolve(false)
      else act.runOnUiThread {
        try {
          val w = findWeb(act.window.decorView)
          if (w == null) promise.resolve(false)
          else {
            if (web?.get() !== w) { w.addJavascriptInterface(JsBridge(), "AsBridge"); web = WeakReference(w) }
            if (Build.VERSION.SDK_INT >= 26) w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            promise.resolve(true)
          }
        } catch (e: Exception) { promise.resolve(false) }
      }
    }

    AsyncFunction("evalJs") { code: String, promise: Promise ->
      main.post {
        val w = web?.get()
        if (w == null) promise.resolve(false)
        else try { w.evaluateJavascript(code, null); promise.resolve(true) } catch (e: Exception) { promise.resolve(false) }
      }
    }

    OnCreate {
      WorkService.onStopRequested = {
        try { sendEvent("onBgStop", mapOf("t" to System.currentTimeMillis().toDouble())) } catch (e: Exception) { }
      }
    }

    AsyncFunction("bgStart") { title: String, text: String ->
      val c = ctx()
      if (Build.VERSION.SDK_INT >= 33) {
        val act = appContext.currentActivity
        if (act != null && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
          act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4712)
        }
      }
      WorkService.title = title
      WorkService.text = text
      WorkService.progress = -1
      WorkService.wantRun = true
      val i = Intent(c, WorkService::class.java).setAction(WorkService.ACTION_START)
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
      true
    }

    AsyncFunction("bgUpdate") { text: String, pct: Int ->
      if (WorkService.running) {
        val c = ctx()
        WorkService.text = text
        WorkService.progress = pct
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(WorkService.NOTIF_ID, WorkService.build(c))
      }
      true
    }

    AsyncFunction("bgStop") {
      val c = ctx()
      WorkService.wantRun = false
      if (WorkService.running) c.stopService(Intent(c, WorkService::class.java))
      true
    }

    // نوم في الخلفية (مؤقتات الصفحة بتتبطأ لما التطبيق يبقى برّه، النوم الأصلي لأ)
    AsyncFunction("sleep") { ms: Int, promise: Promise ->
      Handler(Looper.getMainLooper()).postDelayed({ promise.resolve(true) }, ms.coerceIn(0, 60000).toLong())
    }

    AsyncFunction("batteryOk") {
      val c = ctx()
      val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
      pm.isIgnoringBatteryOptimizations(c.packageName)
    }

    AsyncFunction("askBattery") {
      val c = ctx()
      val act = appContext.currentActivity
      try {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.packageName))
        if (act != null) act.startActivity(i) else { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(i) }
      } catch (e: Exception) {
        val i = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
      }
      true
    }

    // حفظ ملف في فولدر التنزيلات (Download/AudioStory) زي أي تنزيل عادي
    AsyncFunction("saveToDownloads") { path: String, name: String, mime: String ->
      val c = ctx()
      var src = File(path.removePrefix("file://"))
      if (!src.exists()) { try { src = File(java.net.URLDecoder.decode(path.removePrefix("file://"), "UTF-8")) } catch (e: Exception) { } }
      if (!src.exists()) throw IllegalStateException("الملف المؤقت مش موجود: " + src.name)
      if (Build.VERSION.SDK_INT >= 29) {
        val r = c.contentResolver
        val cv = ContentValues()
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AudioStory")
        cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("التنزيلات رفضت إنشاء الملف")
        try {
          val out = r.openOutputStream(uri) ?: throw IllegalStateException("مقدرتش أفتح الملف في التنزيلات")
          out.use { o -> FileInputStream(src).use { input -> input.copyTo(o, 1 shl 16) } }
        } catch (e: Exception) { try { r.delete(uri, null, null) } catch (x: Exception) { }; throw e }
        val done = ContentValues()
        done.put(MediaStore.MediaColumns.IS_PENDING, 0)
        r.update(uri, done, null, null)
        var shown = name
        r.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
          if (cur.moveToFirst()) shown = cur.getString(0) ?: name
        }
        try { src.delete() } catch (e: Exception) { }
        mapOf("where" to ("Download/AudioStory/" + shown))
      } else {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AudioStory")
        dir.mkdirs()
        var f = File(dir, name)
        var k = 1
        while (f.exists()) { f = File(dir, name.substringBeforeLast('.') + " (" + k + ")." + name.substringAfterLast('.')); k++ }
        src.copyTo(f)
        try { src.delete() } catch (e: Exception) { }
        mapOf("where" to f.absolutePath)
      }
    }

    // 5.3.0: حفظ في مجلد جوه Download/AudioStory (مجلد لكل مجموعة ولكل مشروع). نفس الاسم في نفس المجلد بيتبدّل
    // (تنزيل المجموعة تاني مابيعملش نسخ "(1)")
    AsyncFunction("saveToDownloadsIn") { path: String, name: String, mime: String, dir: String ->
      val c = ctx()
      var src = File(path.removePrefix("file://"))
      if (!src.exists()) { try { src = File(java.net.URLDecoder.decode(path.removePrefix("file://"), "UTF-8")) } catch (e: Exception) { } }
      if (!src.exists()) throw IllegalStateException("الملف المؤقت مش موجود: " + src.name)
      val segs = dir.split('/').map { it.replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001f]"), "_").trim().trimStart('.') }.filter { it.isNotEmpty() }
      val sub = segs.joinToString("/")
      if (Build.VERSION.SDK_INT >= 29) {
        val r = c.contentResolver
        val rel = Environment.DIRECTORY_DOWNLOADS + "/AudioStory/" + (if (sub.isEmpty()) "" else "$sub/")
        try {
          r.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?", arrayOf(name, rel), null)?.use { cur ->
            while (cur.moveToNext()) { try { r.delete(android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0)), null, null) } catch (e: Exception) { } }
          }
        } catch (e: Exception) { }
        val cv = ContentValues()
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
        cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("التنزيلات رفضت إنشاء الملف")
        try {
          val out = r.openOutputStream(uri, "wt") ?: throw IllegalStateException("مقدرتش أفتح الملف في التنزيلات")
          out.use { o -> FileInputStream(src).use { input -> input.copyTo(o, 1 shl 20) } }
        } catch (e: Exception) { try { r.delete(uri, null, null) } catch (x: Exception) { }; throw e }
        val done = ContentValues()
        done.put(MediaStore.MediaColumns.IS_PENDING, 0)
        r.update(uri, done, null, null)
        try { src.delete() } catch (e: Exception) { }
        mapOf("where" to ("Download/AudioStory/" + (if (sub.isEmpty()) "" else "$sub/") + name))
      } else {
        val dirF = File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AudioStory"), sub)
        dirF.mkdirs()
        val f = File(dirF, name)
        src.copyTo(f, overwrite = true)
        try { src.delete() } catch (e: Exception) { }
        mapOf("where" to f.absolutePath)
      }
    }

    // 5.3.1: حفظ الملف الناتج جنب الصوتية في نفس مجلدها (المجلد اللي اخترته بـ «مجلد كامل»). نفس الاسم بيتبدّل.
    AsyncFunction("saveToDocDir") { path: String, name: String, mime: String, dirUri: String ->
      val c = ctx()
      val r = c.contentResolver
      var src = File(path.removePrefix("file://"))
      if (!src.exists()) { try { src = File(java.net.URLDecoder.decode(path.removePrefix("file://"), "UTF-8")) } catch (e: Exception) { } }
      if (!src.exists()) throw IllegalStateException("الملف المؤقت مش موجود: " + src.name)
      var parent = Uri.parse(dirUri)
      if (!android.provider.DocumentsContract.isDocumentUri(c, parent))
        parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(parent, android.provider.DocumentsContract.getTreeDocumentId(parent))
      val parentId = android.provider.DocumentsContract.getDocumentId(parent)
      try {
        val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(parent, parentId)
        r.query(kids, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cur ->
          while (cur.moveToNext()) {
            if (cur.getString(1) == name) {
              try { android.provider.DocumentsContract.deleteDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(parent, cur.getString(0))) } catch (e: Exception) { }
            }
          }
        }
      } catch (e: Exception) { }
      val doc = android.provider.DocumentsContract.createDocument(r, parent, mime, name) ?: throw IllegalStateException("المجلد رفض إنشاء الملف")
      try {
        val out = r.openOutputStream(doc, "wt") ?: throw IllegalStateException("مقدرتش أفتح الملف")
        out.use { o -> FileInputStream(src).use { input -> input.copyTo(o, 1 shl 20) } }
      } catch (e: Exception) { try { android.provider.DocumentsContract.deleteDocument(r, doc) } catch (x: Exception) { }; throw e }
      try { src.delete() } catch (e: Exception) { }
      mapOf("where" to name)
    }

    // ── 5.4.0 «وضع NPU»: محرك الكلام اللي في النظام (على الجهاز) ──
    // كله في خيط لوحده: الشغل ده بياخد وقت ومايصحش يقفل طابور باقي الأوامر
    AsyncFunction("npuInfo") { lang: String, promise: Promise ->
      Thread {
        try { promise.resolve(NpuSpeech.info(ctx(), lang)) }
        catch (e: Throwable) { promise.reject("ERR_NPU", e.message ?: e.toString(), e) }
      }.start()
    }

    // إذن الميكروفون: بعض المحركات بترفض من غيره حتى لو الصوت جاي من ملف
    AsyncFunction("npuEnsureMic") { promise: Promise ->
      Thread {
        try {
          val c = ctx()
          if (NpuSpeech.micGranted(c)) { promise.resolve(true); return@Thread }
          val act = appContext.currentActivity
          if (act == null || Build.VERSION.SDK_INT < 23) { promise.resolve(false); return@Thread }
          main.post { try { act.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4713) } catch (e: Exception) { } }
          var waited = 0
          while (waited < 30000 && !NpuSpeech.micGranted(c)) { Thread.sleep(300); waited += 300 }
          promise.resolve(NpuSpeech.micGranted(c))
        } catch (e: Throwable) { promise.resolve(false) }
      }.start()
    }

    AsyncFunction("npuRecognizeFile") { raw: String, start: Double, count: Double, lang: String, timing: Boolean, chunkSec: Int, promise: Promise ->
      Thread {
        try { promise.resolve(NpuSpeech.recognizeFile(ctx(), raw, start.toLong(), count.toLong(), lang, timing, chunkSec)) }
        catch (e: NpuSpeech.NpuError) { promise.reject(e.code, e.message ?: e.code, e) }
        catch (e: Throwable) { promise.reject("ERR_NPU", e.message ?: e.toString(), e) }
      }.start()
    }

    // قطعة من شغل التطبيق: PCM 16kHz mono int16 بصيغة base64
    AsyncFunction("npuRecognizeB64") { b64: String, lang: String, timing: Boolean, chunkSec: Int, promise: Promise ->
      Thread {
        try {
          var raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
          // لو جاية WAV (فيها هيدر) نشيل الهيدر
          if (raw.size > 44 && raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() && raw[2] == 'F'.code.toByte() && raw[3] == 'F'.code.toByte()) raw = raw.copyOfRange(44, raw.size)
          promise.resolve(NpuSpeech.recognizePcm(ctx(), raw, lang, timing, chunkSec))
        }
        catch (e: NpuSpeech.NpuError) { promise.reject(e.code, e.message ?: e.code, e) }
        catch (e: Throwable) { promise.reject("ERR_NPU", e.message ?: e.toString(), e) }
      }.start()
    }

    AsyncFunction("npuCancel") { NpuSpeech.cancelReq = true; true }

    AsyncFunction("npuDownload") { lang: String, promise: Promise ->
      Thread { try { promise.resolve(NpuSpeech.download(ctx(), lang)) } catch (e: Throwable) { promise.resolve(false) } }.start()
    }

    AsyncFunction("pcmToWav") { raw: String, start: Double, count: Double, out: String -> NpuSpeech.pcmToWav(raw, start.toLong(), count.toLong(), out) }

    // نسخ تقرير الاختبار
    AsyncFunction("copyText") { text: String ->
      val c = ctx()
      val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
      cm.setPrimaryClip(android.content.ClipData.newPlainText("AudioStory NPU", text))
      true
    }

    // صفحة التطبيق (WebView) تفضل بأولوية عالية حتى وهي مش ظاهرة ⇒ أندرويد مايقفلهاش وإنت برّه التطبيق
    // 5.4.0: إشعار «رجعت للـ CPU» (أو وقف) — بيطلب إذن الإشعارات لو مش متاح
    AsyncFunction("notifyAlert") { title: String, text: String ->
      val c = ctx()
      if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        val act = appContext.currentActivity
        if (act != null) act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4713)
        false
      } else WorkService.alert(c, title, text)
    }

    AsyncFunction("pinWebViews") { promise: Promise ->
      val act = appContext.currentActivity
      if (act == null || Build.VERSION.SDK_INT < 26) promise.resolve(0)
      else act.runOnUiThread { // لازم يتعمل على خيط الواجهة
        var n = 0
        fun walk(v: View) {
          if (v is WebView) { v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); n++ }
          if (v is ViewGroup) { for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
        }
        try { walk(act.window.decorView); promise.resolve(n) } catch (e: Exception) { promise.resolve(n) }
      }
    }
  }
}
