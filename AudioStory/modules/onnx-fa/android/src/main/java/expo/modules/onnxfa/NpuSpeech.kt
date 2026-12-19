package expo.modules.onnxfa

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// 5.4.0 «وضع NPU»: محرك الكلام اللي جوه النظام (SpeechRecognizer.createOnDeviceSpeechRecognizer)
// بيشتغل على معالج الذكاء الاصطناعي في الموبايل (لو الشركة المصنعة عاملة كده) ومن غير نت.
// بنديله الصوت من ملف (EXTRA_AUDIO_SOURCE: PCM 16-bit mono 16kHz عن طريق pipe) ونطلب وقت كل كلمة (أندرويد 14+).
// كل الدوال هنا بتستنى (blocking) — لازم تتنادى من خيط في الخلفية، مش من خيط الواجهة.
object NpuSpeech {
  private const val SR = 16000
  private val main = Handler(Looper.getMainLooper())

  class NpuError(val code: String, msg: String) : Exception(msg)

  // 3 صوت، 5 طلب، 9 إذن، 11 الخدمة اتقفلت، 12 لغة مش مدعومة، 13 حزمة اللغة مش متنزّلة، 14/15 متابعة التنزيل
  private val FATAL = setOf(3, 5, 9, 11, 12, 13, 14, 15)

  // زرار «إيقاف»: بيقطع الجلسة الشغّالة فوراً
  @Volatile var cancelReq = false

  // ── اسم المحرك ──
  private fun onDeviceComponent(): String {
    try {
      val id = Resources.getSystem().getIdentifier("config_defaultOnDeviceSpeechRecognitionService", "string", "android")
      if (id != 0) { val s = Resources.getSystem().getString(id); if (s.isNotBlank()) return s }
    } catch (e: Exception) { }
    return ""
  }

  private fun labelOf(ctx: Context, pkg: String): String {
    return try {
      val pm = ctx.packageManager
      @Suppress("DEPRECATION")
      pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { "" }
  }

  fun micGranted(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

  private fun baseIntent(lang: String): Intent {
    val it = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    if (lang.isNotBlank()) it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
    it.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
    it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    return it
  }

  // معلومات المحرك: موجود ولا لأ، اسمه، اللغات اللي متنزّلة/مدعومة، و NNAPI في ONNX Runtime
  fun info(ctx: Context, lang: String): Map<String, Any> {
    val sdk = Build.VERSION.SDK_INT
    val m = HashMap<String, Any>()
    m["sdk"] = sdk
    m["release"] = Build.VERSION.RELEASE ?: ""
    m["device"] = (Build.MANUFACTURER ?: "") + " " + (Build.MODEL ?: "")
    m["soc"] = if (sdk >= 31) ((Build.SOC_MANUFACTURER ?: "") + " " + (Build.SOC_MODEL ?: "")).trim() else (Build.HARDWARE ?: "")
    m["onDeviceApi"] = sdk >= 31
    m["audioSourceApi"] = sdk >= 33
    m["wordTimingApi"] = sdk >= 34
    m["mic"] = micGranted(ctx)
    var avail = false
    if (sdk >= 31) { try { avail = SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) } catch (e: Exception) { m["availErr"] = e.toString() } }
    m["available"] = avail
    try { m["anyRecognizer"] = SpeechRecognizer.isRecognitionAvailable(ctx) } catch (e: Exception) { m["anyRecognizer"] = false }
    val comp = onDeviceComponent()
    m["component"] = comp
    val cn = if (comp.isNotEmpty()) ComponentName.unflattenFromString(comp) else null
    m["enginePkg"] = cn?.packageName ?: ""
    m["engineName"] = if (cn != null) labelOf(ctx, cn.packageName) else ""
    try {
      @Suppress("DEPRECATION")
      val svcs = ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
      m["services"] = svcs.map { r -> (r.loadLabel(ctx.packageManager)?.toString() ?: "") + " (" + r.serviceInfo.packageName + ")" }
    } catch (e: Exception) { m["services"] = listOf<String>() }
    try { m["ortProviders"] = ai.onnxruntime.OrtEnvironment.getAvailableProviders().map { it.name } } catch (e: Throwable) { m["ortProviders"] = listOf<String>() }

    if (avail && sdk >= 33) {
      val latch = CountDownLatch(1)
      var rec: SpeechRecognizer? = null
      main.post {
        try {
          val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
          rec = r
          r.checkRecognitionSupport(baseIntent(lang), ctx.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
              m["installed"] = s.installedOnDeviceLanguages.toList()
              m["supported"] = s.supportedOnDeviceLanguages.toList()
              m["pending"] = s.pendingOnDeviceLanguages.toList()
              m["online"] = s.onlineLanguages.toList()
              latch.countDown()
            }
            override fun onError(error: Int) { m["langErr"] = error; latch.countDown() }
          })
        } catch (e: Throwable) { m["langErr"] = e.toString(); latch.countDown() }
      }
      if (!latch.await(8, TimeUnit.SECONDS)) m["langErr"] = "timeout"
      main.post { try { rec?.destroy() } catch (e: Throwable) { } }
    }
    return m
  }

  // تنزيل حزمة اللغة على الجهاز (النظام هو اللي بينزّلها؛ التفريغ نفسه بيفضل على الموبايل)
  fun download(ctx: Context, lang: String): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    val latch = CountDownLatch(1)
    var ok = false
    main.post {
      var r: SpeechRecognizer? = null
      try { r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx); r.triggerModelDownload(baseIntent(lang)); ok = true } catch (e: Throwable) { }
      main.postDelayed({ try { r?.destroy() } catch (e: Throwable) { } }, 3000)
      latch.countDown()
    }
    latch.await(5, TimeUnit.SECONDS)
    return ok
  }

  // ── جلسة واحدة: نكتب الصوت في pipe والمحرك بيقرا منه ──
  private class Part(val text: String, val ms: Long, val hasTs: Boolean)
  private class Sess {
    @Volatile var done = false
    @Volatile var accepted = false
    @Volatile var error = 0
    @Volatile var exc: String? = null
    @Volatile var segmented = false
    @Volatile var timedOut = false
    val parts = ArrayList<Part>()
    val texts = ArrayList<String>()
  }

  private fun collect(s: Sess, b: Bundle?) {
    if (b == null) return
    var got = false
    if (Build.VERSION.SDK_INT >= 34) {
      try {
        val ps = b.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, android.speech.RecognitionPart::class.java)
        if (ps != null && ps.isNotEmpty()) {
          synchronized(s) {
            for (p in ps) {
              val t = (p.formattedText ?: p.rawText ?: "").trim()
              if (t.isNotEmpty()) s.parts.add(Part(t, p.timestampMillis, true))
            }
          }
          got = true
        }
      } catch (e: Throwable) { }
    }
    val rs = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
    val txt = if (rs != null && rs.isNotEmpty()) (rs[0] ?: "").trim() else ""
    synchronized(s) {
      if (txt.isNotEmpty()) s.texts.add(txt)
      if (!got && txt.isNotEmpty()) for (w in txt.split(Regex("\\s+"))) if (w.isNotEmpty()) s.parts.add(Part(w, 0, false))
    }
  }

  private fun session(ctx: Context, pcm: ByteArray, off: Int, len: Int, lang: String, timing: Boolean, timeoutMs: Long): Sess {
    val s = Sess()
    val pipe = ParcelFileDescriptor.createPipe()
    val readFd = pipe[0]
    val writeFd = pipe[1]
    val latch = CountDownLatch(1)
    var rec: SpeechRecognizer? = null
    main.post {
      try {
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
          override fun onReadyForSpeech(params: Bundle?) { s.accepted = true }
          override fun onBeginningOfSpeech() { s.accepted = true }
          override fun onRmsChanged(rmsdB: Float) { }
          override fun onBufferReceived(buffer: ByteArray?) { }
          override fun onEndOfSpeech() { }
          override fun onError(error: Int) { s.error = error; latch.countDown() }
          override fun onResults(results: Bundle?) { s.accepted = true; collect(s, results); latch.countDown() }
          override fun onPartialResults(partialResults: Bundle?) { }
          override fun onEvent(eventType: Int, params: Bundle?) { }
          override fun onSegmentResults(segmentResults: Bundle) { s.accepted = true; s.segmented = true; collect(s, segmentResults) }
          override fun onEndOfSegmentedSession() { s.segmented = true; latch.countDown() }
        })
        val it = baseIntent(lang)
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SR)
        it.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        if (timing && Build.VERSION.SDK_INT >= 34) {
          it.putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
          it.putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_CONFIDENCE, true)
        }
        r.startListening(it)
      } catch (e: Throwable) { s.exc = e.toString(); latch.countDown() }
    }
    val writer = Thread {
      try {
        ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { o ->
          var p = off
          val end = off + len
          while (p < end && !s.done) { val n = Math.min(32000, end - p); o.write(pcm, p, n); p += n }
        }
      } catch (e: Exception) { }
    }
    writer.start()
    var ok = false
    val until = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < until) {
      if (latch.await(200, TimeUnit.MILLISECONDS)) { ok = true; break }
      if (cancelReq) break
    }
    s.done = true
    if (!ok && !cancelReq) s.timedOut = true
    val fin = CountDownLatch(1)
    main.post {
      try { rec?.cancel() } catch (e: Throwable) { }
      try { rec?.destroy() } catch (e: Throwable) { }
      fin.countDown()
    }
    fin.await(3, TimeUnit.SECONDS)
    try { readFd.close() } catch (e: Exception) { }
    try { writer.join(2000) } catch (e: Exception) { }
    return s
  }

  // ── تقطيع الصوت الطويل: كل قطعة لحد chunkSec ثانية، والقطع عند أهدى 20ms في آخر 4 ثواني (مايقطعش في نص كلمة) ──
  private fun cuts(pcm: ByteArray, n: Int, chunk: Int): List<Int> {
    val out = ArrayList<Int>()
    out.add(0)
    val sb = ByteBuffer.wrap(pcm, 0, n * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    var pos = 0
    while (n - pos > chunk) {
      val hi = pos + chunk
      val lo = Math.max(pos + chunk / 2, hi - 4 * SR)
      var best = hi; var bestE = Double.MAX_VALUE
      var f = lo
      while (f + 320 <= hi) {
        var e = 0.0; var k = 0
        while (k < 320) { val v = sb.get(f + k).toDouble(); e += v * v; k += 4 }
        if (e < bestE) { bestE = e; best = f + 160 }
        f += 320
      }
      out.add(best); pos = best
    }
    out.add(n)
    return out
  }

  private fun estDur(w: String): Double = 0.12 + 0.075 * w.length

  // صوت PCM (16kHz mono int16) ⇒ كلمات بأوقاتها (بالثواني من أول الصوت اللي اتبعت)
  fun recognizePcm(ctx: Context, pcm: ByteArray, lang: String, timing: Boolean, chunkSec: Int): Map<String, Any> {
    if (Build.VERSION.SDK_INT < 31) throw NpuError("NO_API", "محرك الكلام على الجهاز محتاج أندرويد 12 أو أعلى")
    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) throw NpuError("NO_ENGINE", "مفيش محرك كلام على الجهاز في الموبايل ده")
    if (Build.VERSION.SDK_INT < 33) throw NpuError("NO_AUDIO_SOURCE", "إدخال ملف صوت للمحرك محتاج أندرويد 13 أو أعلى")
    cancelReq = false
    val n = pcm.size / 2
    val chunk = Math.max(8, Math.min(120, chunkSec)) * SR
    val bounds = cuts(pcm, n, chunk)
    val words = ArrayList<Map<String, Any>>()
    val texts = ArrayList<String>()
    var accepted = false
    var anyTiming = false
    var anyWords = false
    var sessions = 0
    val errors = ArrayList<Int>()
    val t0 = System.currentTimeMillis()
    for (ci in 0 until bounds.size - 1) {
      var a = bounds[ci]
      val b = bounds[ci + 1]
      var loops = 0
      while (b - a > SR / 4 && loops < 6) {
        loops++
        if (cancelReq) throw NpuError("STOPPED", "اتوقف")
        val durS = (b - a).toDouble() / SR
        val s = session(ctx, pcm, a * 2, (b - a) * 2, lang, timing, (durS * 2500 + 30000).toLong())
        sessions++
        if (cancelReq) throw NpuError("STOPPED", "اتوقف")
        if (s.exc != null) throw NpuError("EXC", "المحرك وقع: " + s.exc)
        if (s.accepted) accepted = true
        if (s.error != 0 && s.error != SpeechRecognizer.ERROR_NO_MATCH && s.error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
          errors.add(s.error)
          // 5.4.1: المحرك مشغول ⇒ نستنى شوية ونعيد نفس القطعة
          if (s.error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && s.parts.isEmpty() && loops < 4) { Thread.sleep(800); continue }
          // أخطاء مابتتصلحش بالإعادة (حزمة اللغة مش متنزّلة، اللغة مش مدعومة، الإذن، المحرك رفض الصوت…) ⇒ نقف فوراً ونرجّع السبب
          // (قبل كده كانت بتتسجّل كملاحظة والقطعة بترجع فاضية ⇒ «مفيش كلام في الملف»)
          if (s.parts.isEmpty() && (!accepted || s.error in FATAL)) throw NpuError("ERR_" + s.error, errName(s.error))
        }
        if (s.timedOut && s.parts.isEmpty()) throw NpuError("TIMEOUT", "المحرك ماردّش في الوقت")
        val base = a.toDouble() / SR
        // أوقات الكلمات: لو جزء (segment) رجع يبدأ من الصفر نزقّه بعد اللي قبله
        val ps: List<Part> = synchronized(s) { ArrayList(s.parts) }
        synchronized(s) { texts.addAll(s.texts) }
        val hasTs = timing && ps.size > 0 && ps.any { it.hasTs } && (ps.size == 1 || ps.any { it.ms > 0 })
        if (hasTs) anyTiming = true
        val tsList = ArrayList<Double?>()
        var last = -1.0
        var shift = 0.0
        for (p in ps) {
          if (!hasTs || !p.hasTs) { tsList.add(null); continue }
          var t = p.ms / 1000.0 + shift
          if (last >= 0 && t < last - 0.3) { shift += last + 0.2 - t; t = last + 0.2 }
          tsList.add(t); last = t
        }
        // الكلمات اللي مالهاش وقت: وقتها بين اللي قبلها واللي بعدها
        val dur = (b - a).toDouble() / SR
        val local = ArrayList<Pair<String, Double>>()
        for (i in ps.indices) {
          for (w in ps[i].text.split(Regex("\\s+"))) if (w.isNotEmpty()) local.add(Pair(w, tsList[i] ?: Double.NaN))
        }
        val ts = DoubleArray(local.size) { local[it].second }
        // كلمات جزء واحد اتقسمت: اللي بعد الأولى مالهاش وقت خاص
        run {
          var i = 0
          for (p in ps) { val k = p.text.split(Regex("\\s+")).count { it.isNotEmpty() }; for (j in 1 until k) if (i + j < ts.size) ts[i + j] = Double.NaN; i += k }
        }
        var i = 0
        while (i < ts.size) {
          if (!ts[i].isNaN()) { i++; continue }
          var j = i; while (j < ts.size && ts[j].isNaN()) j++
          val left = if (i > 0) ts[i - 1] + estDur(local[i - 1].first) * 0.5 else 0.0
          val right = if (j < ts.size) ts[j] else Math.max(left + 0.2 * (j - i), dur)
          val span = Math.max(0.0, right - left)
          for (k in i until j) ts[k] = left + span * (k - i) / (j - i)
          i = j
        }
        var lastEnd = 0.0
        for (k in local.indices) {
          val w = local[k].first
          val st = Math.max(0.0, Math.min(ts[k], dur))
          val nx = if (k + 1 < local.size) Math.min(ts[k + 1], dur) else dur
          var en = Math.min(st + estDur(w), Math.max(st + 0.08, nx))
          if (en > dur) en = Math.max(st + 0.05, dur)
          words.add(mapOf("w" to w, "s" to base + st, "e" to base + en, "t" to (hasTs && !ts[k].isNaN())))
          lastEnd = en
          anyWords = true
        }
        // المحرك وقف بعد أول جملة (من غير جلسة مقطّعة) والصوت لسه فيه كلام ⇒ نكمّل الباقي في جلسة تانية
        if (!s.segmented && hasTs && local.isNotEmpty() && dur - lastEnd > 3.0) { a += Math.max(SR / 2, (lastEnd * SR).toInt()); continue }
        break
      }
    }
    // ولا كلمة والمحرك رجّع أخطاء ⇒ ده فشل مش صمت
    if (!anyWords && errors.isNotEmpty()) throw NpuError("ERR_" + errors[0], errName(errors[0]))
    return mapOf(
      "words" to words,
      "text" to texts.joinToString(" "),
      "wordTiming" to anyTiming,
      "accepted" to accepted,
      "anyWords" to anyWords,
      "sessions" to sessions,
      "errors" to errors,
      "chunks" to (bounds.size - 1),
      "ms" to (System.currentTimeMillis() - t0).toDouble(),
      "sec" to n.toDouble() / SR
    )
  }

  fun recognizeFile(ctx: Context, rawPath: String, start: Long, count: Long, lang: String, timing: Boolean, chunkSec: Int): Map<String, Any> {
    RandomAccessFile(File(rawPath), "r").use { f ->
      val total = f.length() / 2
      val s = Math.max(0L, Math.min(total, start))
      val c = if (count < 0) total - s else Math.max(0L, Math.min(total - s, count))
      if (c > 3L * 3600 * SR) throw NpuError("TOO_LONG", "الملف طويل جداً")
      val b = ByteArray((c * 2).toInt())
      f.seek(s * 2); f.readFully(b)
      return recognizePcm(ctx, b, lang, timing, chunkSec)
    }
  }

  fun errName(e: Int): String = when (e) {
    1 -> "الشبكة (1)"
    2 -> "مهلة الشبكة (2)"
    3 -> "المحرك رفض ملف الصوت / خطأ في الصوت (3)"
    4 -> "خطأ في السيرفر (4)"
    5 -> "خطأ في الطلب — غالباً المحرك مش بيقبل ملف صوت (5)"
    6 -> "مفيش كلام (6)"
    7 -> "مفيش تطابق (7)"
    8 -> "المحرك مشغول (8)"
    9 -> "مفيش إذن الميكروفون (9)"
    10 -> "طلبات كتير (10)"
    11 -> "الخدمة اتقفلت (11)"
    12 -> "اللغة مش مدعومة (12)"
    13 -> "حزمة اللغة مش متنزّلة على الجهاز (13)"
    14 -> "مش قادر يتابع تنزيل اللغة (14)"
    15 -> "مش قادر يتابع تنزيل اللغة (15)"
    else -> "خطأ $e"
  }

  // جزء من ملف PCM الخام ⇒ ملف WAV (لاختبار Whisper على نفس الصوت)
  fun pcmToWav(rawPath: String, start: Long, count: Long, out: String): Double {
    RandomAccessFile(File(rawPath), "r").use { f ->
      val total = f.length() / 2
      val s = Math.max(0L, Math.min(total, start))
      val c = if (count < 0) total - s else Math.max(0L, Math.min(total - s, count))
      val b = ByteArray((c * 2).toInt())
      f.seek(s * 2); f.readFully(b)
      val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
      h.put("RIFF".toByteArray()); h.putInt(36 + b.size); h.put("WAVEfmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)
      h.putInt(SR); h.putInt(SR * 2); h.putShort(2); h.putShort(16); h.put("data".toByteArray()); h.putInt(b.size)
      FileOutputStream(out).use { o -> o.write(h.array()); o.write(b) }
      return c.toDouble() / SR
    }
  }
}
