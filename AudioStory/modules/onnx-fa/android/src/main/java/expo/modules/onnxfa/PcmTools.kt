package expo.modules.onnxfa

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Base64
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

// فك أي ملف صوت (MP3/M4A/WAV/OGG/FLAC…) بأندرويد نفسه لملف PCM خام: 16kHz mono int16 little-endian.
// بيمشي حتة حتة (الذاكرة ثابتة مهما كان الطول)، والعينات بتتكتب ورا بعض بالترتيب ⇒ مفيش زحف في التوقيت.
object PcmTools {
  private const val OUT_RATE = 16000

  // تحويل المعدّل لـ 16kHz بشكل متصل (sinc + Kaiser) — نفس فكرة المحوّل في الصفحة
  private class Resampler(private val inRate: Int, private val pool: ExecutorService?, private val nThreads: Int) {
    private val passthrough = inRate == OUT_RATE
    private val step = inRate / OUT_RATE
    private val stepR = inRate % OUT_RATE
    private val ratio = inRate.toDouble() / OUT_RATE
    private val fc = Math.min(1.0, OUT_RATE.toDouble() / inRate) * 0.92
    private val taps = Math.ceil(10.0 * Math.max(1.0, ratio)).toInt()
    private val bank = arrayOfNulls<FloatArray>(OUT_RATE)
    private var outCount = 0L
    private var i0 = 0L
    private var rem = 0
    private var base = -(taps - 1).toLong()
    private var buf = FloatArray(taps - 1)
    private var bufLen = taps - 1

    private fun i0f(x: Double): Double { var s = 1.0; var t = 1.0; for (k in 1 until 30) { val q = x / 2.0 / k; t *= q * q; s += t }; return s }
    private val beta = 7.0
    private val ib = i0f(beta)
    private fun gcd(a: Int, b: Int): Int { var x = a; var y = b; while (y != 0) { val t = x % y; x = y; y = t }; return x }
    // كل الفلاتر بتتحسب من الأول (قراءة بس بعد كده ⇒ آمنة لكذا خيط)
    init { if (!passthrough) { val g = gcd(inRate, OUT_RATE); var r = 0; while (r < OUT_RATE) { filt(r); r += g } } }

    private fun filt(r: Int): FloatArray {
      val got = bank[r]; if (got != null) return got
      val frac = r.toDouble() / OUT_RATE
      val f = FloatArray(2 * taps); var sum = 0.0
      for (j in 0 until 2 * taps) {
        val t = j - taps + 1 - frac; val x = t / taps
        val w = if (Math.abs(x) >= 1.0) 0.0 else i0f(beta * Math.sqrt(1.0 - x * x)) / ib
        val a = Math.PI * fc * t
        val v = (if (t == 0.0) fc else fc * Math.sin(a) / a) * w
        f[j] = v.toFloat(); sum += v
      }
      for (j in 0 until 2 * taps) f[j] = (f[j] / sum).toFloat()
      bank[r] = f
      return f
    }

    private fun append(x: FloatArray, n: Int) {
      if (bufLen + n > buf.size) { val nb = FloatArray(Math.max(buf.size * 2, bufLen + n)); System.arraycopy(buf, 0, nb, 0, bufLen); buf = nb }
      System.arraycopy(x, 0, buf, bufLen, n); bufLen += n
    }

    // عينات 16kHz الجديدة بتتحط في ob (من غير نداء لكل عينة) وبيرجّع عددها
    var ob = FloatArray(16384)
    private fun room(k: Int) { if (k > ob.size) { val nb = FloatArray(Math.max(k, ob.size * 2)); System.arraycopy(ob, 0, nb, 0, ob.size); ob = nb } }
    // العينة رقم J بتبدأ عند (J*inRate)/16000 بالظبط ⇒ كل حتة من الناتج تتحسب لوحدها على خيط منفصل وبنفس الأرقام بالظبط
    fun push(x: FloatArray, n: Int, final: Boolean): Int {
      if (passthrough) { room(n); System.arraycopy(x, 0, ob, 0, n); return n }
      append(x, n)
      if (!final && bufLen < inRate * 4) return 0 // نجمّع 4 ثواني الأول عشان الخيوط يبقى عندها شغل
      val end = base + bufLen
      if (final) { val z = FloatArray(taps + 1); append(z, z.size) }
      var m = 0; var ii = i0; var rr = rem
      while (if (final) ii < end else ii + taps < end) { m++; ii += step; rr += stepR; if (rr >= OUT_RATE) { rr -= OUT_RATE; ii++ } }
      room(m + 16)
      val b = buf; val bs = base; val out = ob; val j0 = outCount
      val work = { s0: Int, e0: Int ->
        val p = (j0 + s0) * inRate.toLong()
        var i = p / OUT_RATE; var r = (p % OUT_RATE).toInt()
        var q = s0
        while (q < e0) {
          val f = bank[r]!!; val o = (i - taps + 1 - bs).toInt(); var acc = 0.0
          var j = 0; val L = f.size
          while (j < L) { acc += f[j] * b[o + j]; j++ }
          out[q] = acc.toFloat()
          i += step; r += stepR; if (r >= OUT_RATE) { r -= OUT_RATE; i++ }
          q++
        }
      }
      if (pool == null || nThreads <= 1 || m < 8000) work(0, m)
      else {
        val per = (m + nThreads - 1) / nThreads
        val fs = ArrayList<Future<*>>()
        var s0 = 0
        while (s0 < m) { val a = s0; val e = Math.min(m, s0 + per); fs.add(pool.submit(Runnable { work(a, e) })); s0 = e }
        for (f in fs) f.get()
      }
      i0 = ii; rem = rr; outCount += m
      val keep = i0 - taps + 1
      if (keep > base) { val d = (keep - base).toInt(); if (d < bufLen) { System.arraycopy(buf, d, buf, 0, bufLen - d); bufLen -= d } else bufLen = 0; base = keep }
      return m
    }
  }

  // بيرجّع: n (عدد العينات)، sum (مجموع القيم)، mn/mx (أقل وأعلى قيمة) — عشان الصفحة تظبط مستوى الصوت بنفس طريقة 5.1
  fun decode(srcPath: String, outPath: String, threads: Int, onProgress: (Double, Double) -> Unit): Map<String, Any> {
    val nt = Math.max(1, Math.min(8, threads))
    val pool: ExecutorService? = if (nt > 1) Executors.newFixedThreadPool(nt) else null
    val ex = MediaExtractor()
    ex.setDataSource(srcPath)
    var track = -1
    var fmt: MediaFormat? = null
    for (i in 0 until ex.trackCount) {
      val f = ex.getTrackFormat(i)
      val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
      if (mime.startsWith("audio/")) { track = i; fmt = f; break }
    }
    if (track < 0 || fmt == null) { ex.release(); throw IllegalStateException("مافيش صوت في الملف") }
    ex.selectTrack(track)
    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
    val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
    val codec = MediaCodec.createDecoderByType(mime)
    codec.configure(fmt, null, null, 0)
    codec.start()
    var rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
    var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
    var isFloat = false
    var rs: Resampler? = null
    val info = MediaCodec.BufferInfo()
    val os = BufferedOutputStream(FileOutputStream(outPath), 1 shl 20)
    var wb = ByteArray(32768)
    var n = 0L
    var sum = 0.0
    var mn = 0.0
    var mx = 0.0
    var inDone = false
    var outDone = false
    var lastP = 0L
    var mono = FloatArray(8192)
    // كتابة دفعة واحدة (مش عينة عينة)
    fun flush(r: Resampler, c: Int) {
      if (c <= 0) return
      if (wb.size < c * 2) wb = ByteArray(c * 2)
      val o = r.ob
      for (i in 0 until c) {
        val v = o[i]; val cl = if (v > 1f) 1f else if (v < -1f) -1f else v
        val q = Math.round(cl * 32767f)
        wb[2 * i] = (q and 0xFF).toByte(); wb[2 * i + 1] = ((q shr 8) and 0xFF).toByte()
        val d = q / 32768.0
        sum += d; if (d < mn) mn = d; if (d > mx) mx = d
      }
      os.write(wb, 0, c * 2); n += c
    }
    try {
      while (!outDone) {
        // نملا كل خانات الدخل الفاضية من غير استنى
        while (!inDone) {
          val ii = codec.dequeueInputBuffer(0)
          if (ii < 0) break
          val ib = codec.getInputBuffer(ii)
          val sz = if (ib != null) ex.readSampleData(ib, 0) else -1
          if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
          else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
        }
        val oi = codec.dequeueOutputBuffer(info, 2000)
        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          val of = codec.outputFormat
          if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
          if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          isFloat = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        } else if (oi >= 0) {
          val ob: ByteBuffer? = codec.getOutputBuffer(oi)
          if (ob != null && info.size > 0) {
            val r = rs ?: Resampler(rate, pool, nt).also { rs = it }
            ob.position(info.offset); ob.limit(info.offset + info.size)
            val bb = ob.slice().order(ByteOrder.nativeOrder())
            val cc = Math.max(1, ch)
            val frames = if (isFloat) info.size / 4 / cc else info.size / 2 / cc
            if (mono.size < frames) mono = FloatArray(frames)
            if (isFloat) { val fb = bb.asFloatBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until cc) s += fb.get(i * cc + c); mono[i] = s / cc } }
            else { val sb = bb.asShortBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until cc) s += sb.get(i * cc + c) / 32768f; mono[i] = s / cc } }
            flush(r, r.push(mono, frames, false))
          }
          codec.releaseOutputBuffer(oi, false)
          if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
        }
        val now = System.currentTimeMillis()
        if (now - lastP > 700) { lastP = now; onProgress(if (durUs > 0) Math.min(0.999, info.presentationTimeUs.toDouble() / durUs) else -1.0, n / 16000.0) }
      }
      rs?.let { flush(it, it.push(FloatArray(0), 0, true)) }
    } finally {
      try { os.close() } catch (e: Exception) { }
      try { codec.stop() } catch (e: Exception) { }
      try { codec.release() } catch (e: Exception) { }
      try { ex.release() } catch (e: Exception) { }
      try { pool?.shutdownNow() } catch (e: Exception) { }
    }
    onProgress(1.0, n / 16000.0)
    return mapOf("n" to n.toDouble(), "sum" to sum, "mn" to mn, "mx" to mx)
  }

  // قراءة عينات [start, start+count) كـ base64 (int16 little-endian)
  fun read(path: String, start: Double, count: Int): String {
    RandomAccessFile(File(path), "r").use { f ->
      val total = f.length() / 2
      val s = Math.max(0L, Math.min(total, start.toLong()))
      val c = Math.max(0L, Math.min(total - s, count.toLong())).toInt()
      val b = ByteArray(c * 2)
      f.seek(s * 2); f.readFully(b)
      return Base64.encodeToString(b, Base64.NO_WRAP)
    }
  }

  // طاقة كل 20ms (نفس حساب speechMask في الصفحة بالظبط: كل عينة تانية، بعد ظبط المستوى) ⇒ base64 float32
  fun energy(path: String, mean: Double, gain: Double, f0: Double, nf: Int): String {
    val F = 320
    RandomAccessFile(File(path), "r").use { f ->
      val total = f.length() / 2
      val first = Math.max(0L, f0.toLong())
      val frames = Math.max(0L, Math.min(nf.toLong(), total / F - first)).toInt()
      val raw = ByteArray(frames * F * 2)
      f.seek(first * F * 2); f.readFully(raw)
      val sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
      val out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
      val m = mean.toFloat(); val g = gain.toFloat()
      for (fr in 0 until frames) {
        var e = 0.0; val o = fr * F; var k = 0
        while (k < F) { val v = ((sb.get(o + k) / 32768.0).toFloat() - m) * g; e += (v * v).toDouble(); k += 2 }
        out.putFloat(Math.sqrt(e / 160.0).toFloat())
      }
      return Base64.encodeToString(out.array(), Base64.NO_WRAP)
    }
  }

  // نسخ الملف: الحتة جاية base64 ⇒ فكها هنا (أسرع بكتير من JS) وضيفها لآخر الملف
  fun append(path: String, b64: String, first: Boolean): Boolean {
    val b = Base64.decode(b64, Base64.DEFAULT)
    FileOutputStream(path, !first).use { it.write(b) }
    return true
  }

  fun size(path: String): Double { val f = File(path); return if (f.exists()) (f.length() / 2).toDouble() else -1.0 }
  fun delete(path: String): Boolean { val f = File(path); return !f.exists() || f.delete() }
}
