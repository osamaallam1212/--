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
  // startJ/g0: وضع «جزء» (فك بالتوازي): أول عينة خارجة رقمها startJ، وأول عينة داخلة رقمها g0 في الملف كله
  // ⇒ كل عينة خارجة بتتحسب من نفس العينات الداخلة وبنفس الفلتر بالظبط زي الفك المتسلسل
  private class Resampler(private val inRate: Int, private val pool: ExecutorService?, private val nThreads: Int, startJ: Long = 0L, g0: Long = Long.MIN_VALUE) {
    private val seg = g0 != Long.MIN_VALUE
    private val passthrough = inRate == OUT_RATE
    private val step = inRate / OUT_RATE
    private val stepR = inRate % OUT_RATE
    private val ratio = inRate.toDouble() / OUT_RATE
    private val fc = Math.min(1.0, OUT_RATE.toDouble() / inRate) * 0.92
    private val taps = Math.ceil(10.0 * Math.max(1.0, ratio)).toInt()
    private val bank = arrayOfNulls<FloatArray>(OUT_RATE)
    var outCount = if (seg) startJ else 0L
      private set
    private var i0 = if (seg) startJ * inRate / OUT_RATE else 0L
    private var rem = if (seg) ((startJ * inRate) % OUT_RATE).toInt() else 0
    private var base = if (seg) g0 else -(taps - 1).toLong()
    private var buf = FloatArray(if (seg) 8192 else taps - 1)
    private var bufLen = if (seg) 0 else taps - 1
    private var pos = if (seg) g0 else 0L // رقم العينة الداخلة الجاية (للنسخ المباشر لما المعدّل 16kHz أصلاً)

    private fun i0f(x: Double): Double { var s = 1.0; var t = 1.0; for (k in 1 until 30) { val q = x / 2.0 / k; t *= q * q; s += t }; return s }
    private val beta = 7.0
    private val ib = i0f(beta)
    private fun gcd(a: Int, b: Int): Int { var x = a; var y = b; while (y != 0) { val t = x % y; x = y; y = t }; return x }
    // كل الفلاتر بتتحسب من الأول (قراءة بس بعد كده ⇒ آمنة لكذا خيط)
    init { if (seg && !passthrough && i0 - taps + 1 < g0) throw IllegalStateException("بداية الجزء قبل أول عينة متاحة") }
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
    // limitJ: أول عينة خارجة مش بتاعة الجزء ده (الجزء اللي بعده هو اللي يحسبها)
    fun push(x: FloatArray, n: Int, final: Boolean, limitJ: Long = Long.MAX_VALUE): Int {
      if (passthrough) {
        val a = Math.min(n.toLong(), Math.max(0L, outCount - pos)).toInt()
        val b = Math.max(a.toLong(), Math.min(n.toLong(), limitJ - pos)).toInt()
        pos += n
        val c = b - a; room(c); System.arraycopy(x, a, ob, 0, c); outCount += c; return c
      }
      append(x, n)
      if (!seg && !final && bufLen < inRate * 4) return 0 // نجمّع 4 ثواني الأول عشان الخيوط يبقى عندها شغل
      val end = base + bufLen
      if (final) { val z = FloatArray(taps + 1); append(z, z.size) }
      var m = 0; var ii = i0; var rr = rem
      while ((if (final) ii < end else ii + taps < end) && outCount + m < limitJ) { m++; ii += step; rr += stepR; if (rr >= OUT_RATE) { rr -= OUT_RATE; ii++ } }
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
  // + parts: عدد الأجزاء اللي اتفكت في نفس الوقت (1 = متسلسل)، why: سبب الرجوع للمتسلسل لو حصل
  fun decode(srcPath: String, outPath: String, threads: Int, onProgress: (Double, Double) -> Unit): Map<String, Any> {
    val nt = Math.max(1, Math.min(8, threads))
    var why = ""
    if (nt > 1) {
      try { val r = decodePar(srcPath, outPath, nt, onProgress); if (r != null) return r; why = "" }
      catch (e: Throwable) { why = e.message ?: e.toString(); try { File(outPath).delete() } catch (x: Exception) { } }
    }
    val r = decodeSeq(srcPath, outPath, nt, onProgress)
    return r + mapOf("parts" to 1.0, "why" to why)
  }

  // ══ فك بالتوازي ══
  // الملف بيتقسم K جزء؛ كل جزء ليه MediaExtractor + MediaCodec لوحده ويبدأ قبل حدّه بـ 3 ثواني (تسخين للمفكّك)
  // وبيكمّل بعد حدّه شوية. الحدود بتتحدد بتوقيت أول «بلوك» خارج من المفكّك ⇒ كل بلوك بيتاخد من جزء واحد بس
  // ونفس محتواه بالظبط زي الفك المتسلسل. رقم كل عينة في الملف كله = round(pts·rate) − D (D ثابت بيتقاس في الأول)
  // ولو أي فحص للاستمرارية ماطابقش ⇒ نرجع للفك المتسلسل (التوقيت لازم يبقى مطابق 100%).
  private fun gIdx(pts: Long, rate: Int): Long = Math.round(pts.toDouble() * rate / 1e6)
  private fun ceilDiv(a: Long, b: Long): Long = if (a >= 0) (a + b - 1) / b else -((-a) / b)

  private fun openAudio(src: String): Triple<MediaExtractor, Int, MediaFormat> {
    val ex = MediaExtractor()
    try {
      ex.setDataSource(src)
      for (i in 0 until ex.trackCount) {
        val f = ex.getTrackFormat(i)
        if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { ex.selectTrack(i); return Triple(ex, i, f) }
      }
    } catch (e: Throwable) { ex.release(); throw e }
    ex.release(); throw IllegalStateException("مافيش صوت في الملف")
  }

  // بيفك البلوكات بالترتيب ويدّي لكل بلوك: توقيته، وعيناته mono. stop() ترجع true ⇒ يقف.
  private class Dec(val ex: MediaExtractor, val codec: MediaCodec, fmt: MediaFormat) {
    var rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
    var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
    var isFloat = false
    var mono = FloatArray(8192)
    var inDone = false
    var lastPts = 0L
    // onBuf(pts, frames, eos) ⇒ true = كفاية
    fun run(onBuf: (Long, Int, Boolean) -> Boolean) {
      val info = MediaCodec.BufferInfo()
      while (true) {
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
          val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
          var frames = 0
          val ob: ByteBuffer? = codec.getOutputBuffer(oi)
          if (ob != null && info.size > 0) {
            ob.position(info.offset); ob.limit(info.offset + info.size)
            val bb = ob.slice().order(ByteOrder.nativeOrder())
            val cc = Math.max(1, ch)
            frames = if (isFloat) info.size / 4 / cc else info.size / 2 / cc
            if (mono.size < frames) mono = FloatArray(frames)
            if (isFloat) { val fb = bb.asFloatBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until cc) s += fb.get(i * cc + c); mono[i] = s / cc } }
            else { val sb = bb.asShortBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until cc) s += sb.get(i * cc + c) / 32768f; mono[i] = s / cc } }
          }
          codec.releaseOutputBuffer(oi, false)
          lastPts = info.presentationTimeUs
          if (onBuf(info.presentationTimeUs, frames, eos) || eos) return
        }
      }
    }
  }

  private class Part(val k: Int, val tStart: Long, val tEnd: Long, val last: Boolean) {
    @Volatile var done = 0L
    var startJ = -1L; var endJ = -1L; var startA = -1L; var endA = -1L
    var n = 0L; var sum = 0.0; var mn = 0.0; var mx = 0.0
    var err: Throwable? = null
  }

  private fun decodePar(src: String, outPath: String, nt: Int, onProgress: (Double, Double) -> Unit): Map<String, Any>? {
    // 1) فحص: المعدّل الحقيقي، وD، وإن التوقيت ماشي بالعدّ (مش تقريبي)
    val (ex0, track, fmt) = openAudio(src)
    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
    val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
    var K = Math.min(nt, (durUs / 120_000_000L).toInt()) // جزء لكل دقيقتين على الأقل
    if (durUs <= 0 || K < 2) { ex0.release(); return null }
    var rate = 0; var D = 0L; var jStart = 0
    run {
      val codec = MediaCodec.createDecoderByType(mime)
      try {
        codec.configure(fmt, null, null, 0); codec.start()
        val d = Dec(ex0, codec, fmt)
        val pts = ArrayList<Long>(); val cum = ArrayList<Long>(); var c = 0L
        d.run { p, f, _ -> if (f > 0) { pts.add(p); cum.add(c); c += f }; pts.size >= 40 }
        rate = d.rate
        if (pts.size < 12) throw IllegalStateException("الملف قصير على التقسيم")
        val m = pts.size; val Ds = LongArray(m) { gIdx(pts[it], rate) - cum[it] }
        D = Ds[m - 1]; jStart = m - 1
        while (jStart > 0 && Ds[jStart - 1] == D) jStart--
        if (jStart > 3) throw IllegalStateException("توقيت البلوكات مش ماشي بالعدّ")
      } finally { try { codec.stop() } catch (e: Exception) { }; try { codec.release() } catch (e: Exception) { }; ex0.release() }
    }
    // 2) مفكّكات: واحد لكل جزء (لو الجهاز رفض عدد كبير بنقلّل)
    val codecs = ArrayList<MediaCodec>()
    try {
      while (codecs.size < K) {
        val c = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) { null } ?: break
        try { c.configure(fmt, null, null, 0); c.start() } catch (e: Exception) { try { c.release() } catch (x: Exception) { }; break }
        codecs.add(c)
      }
    } catch (e: Throwable) { for (c in codecs) try { c.release() } catch (x: Exception) { }; throw e }
    K = codecs.size
    if (K < 2) { for (c in codecs) try { c.stop(); c.release() } catch (x: Exception) { }; return null }

    try { File(outPath).delete() } catch (e: Exception) { }
    val parts = List(K) { k -> Part(k, if (k == 0) -1L else durUs * k / K, if (k == K - 1) Long.MAX_VALUE else durUs * (k + 1) / K, k == K - 1) }
    val abort = java.util.concurrent.atomic.AtomicBoolean(false)
    val seekable = mime == "audio/mp4a-latm" || mime == "audio/raw"
    val ths = parts.map { pt -> Thread {
      val codec = codecs[pt.k]
      var ex: MediaExtractor? = null
      var raf: RandomAccessFile? = null
      try {
        val (e, _, _) = openAudio(src); ex = e
        if (pt.k > 0) {
          val pre = pt.tStart - 3_000_000L
          if (seekable) e.seekTo(Math.max(0L, pre), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
          else while (true) { if (abort.get()) throw IllegalStateException("abort"); val t = e.sampleTime; if (t < 0) throw IllegalStateException("الملف خلص قبل الجزء " + pt.k); if (t >= pre) break; e.advance() }
        }
        val d = Dec(e, codec, fmt)
        val rf = RandomAccessFile(outPath, "rw"); raf = rf
        val wb = ByteArray(1 shl 20); var wl = 0
        var rs: Resampler? = null
        var limit = Long.MAX_VALUE
        var feeding = pt.k == 0
        var gNext = 0L
        var bi = 0
        var pend = FloatArray(0); var pl = 0
        val f0 = if (pt.k == 0) 0L else pt.tStart
        fun out(r: Resampler, c: Int) {
          val o = r.ob; var i = 0
          while (i < c) {
            if (wl + 2 > wb.size) { rf.write(wb, 0, wl); wl = 0 }
            val v = o[i]; val cl = if (v > 1f) 1f else if (v < -1f) -1f else v
            val q = Math.round(cl * 32767f)
            wb[wl++] = (q and 0xFF).toByte(); wb[wl++] = ((q shr 8) and 0xFF).toByte()
            val dd = q / 32768.0
            pt.sum += dd; if (dd < pt.mn) pt.mn = dd; if (dd > pt.mx) pt.mx = dd
            i++
          }
          pt.n += c; pt.done = pt.n
        }
        if (pt.k == 0) { rs = Resampler(rate, null, 1); pt.startJ = 0; pt.startA = 0; rf.seek(0) }
        d.run { p, frames, eos ->
          if (abort.get()) throw IllegalStateException("abort")
          if (d.rate != rate) throw IllegalStateException("معدّل الصوت اتغيّر في النص")
          if (frames > 0) {
            // فحص الاستمرارية: رقم أول عينة في البلوك من توقيته لازم يساوي العدّ الفعلي
            if (pt.k == 0) { if (bi >= jStart && gIdx(p, rate) - D != gNext) throw IllegalStateException("توقيت بلوك مش مطابق (جزء 0)") }
            else if (!feeding) { if (p >= pt.tStart - 1_000_000L) { feeding = true; gNext = gIdx(p, rate) - D } }
            else if (gIdx(p, rate) - D != gNext) throw IllegalStateException("توقيت بلوك مش مطابق (جزء " + pt.k + ")")
            bi++
            if (feeding) {
              if (rs == null && p >= pt.tStart) {
                pt.startA = gNext; pt.startJ = ceilDiv(gNext * OUT_RATE, rate.toLong())
                val g0 = gNext - pl
                rs = Resampler(rate, null, 1, pt.startJ, g0)
                rf.seek(pt.startJ * 2)
                if (pl > 0) out(rs!!, rs!!.push(pend, pl, false, limit))
                pl = 0; pend = FloatArray(0)
              }
              if (!pt.last && pt.endA < 0 && p >= pt.tEnd) { pt.endA = gNext; pt.endJ = ceilDiv(gNext * OUT_RATE, rate.toLong()); limit = pt.endJ }
              val r = rs
              if (r == null) { if (pl + frames > pend.size) pend = pend.copyOf(Math.max(pend.size * 2, pl + frames + 4096)); System.arraycopy(d.mono, 0, pend, pl, frames); pl += frames }
              else out(r, r.push(d.mono, frames, false, limit))
              gNext += frames
            }
          }
          val r = rs
          if (eos) {
            if (r == null) throw IllegalStateException("الملف خلص قبل بداية الجزء " + pt.k)
            if (!pt.last && pt.endA < 0) throw IllegalStateException("الملف خلص قبل نهاية الجزء " + pt.k)
            out(r, r.push(FloatArray(0), 0, true, limit))
          }
          r != null && limit != Long.MAX_VALUE && r.outCount >= limit
        }
        if (wl > 0) rf.write(wb, 0, wl)
        val r = rs ?: throw IllegalStateException("الجزء " + pt.k + " مافيهوش صوت")
        if (pt.last) pt.endJ = r.outCount
        if (r.outCount != pt.endJ || pt.startJ + pt.n != pt.endJ) throw IllegalStateException("الجزء " + pt.k + " ناقص")
      } catch (e: Throwable) { pt.err = e; abort.set(true) }
      finally {
        try { raf?.close() } catch (x: Exception) { }
        try { codec.stop() } catch (x: Exception) { }
        try { codec.release() } catch (x: Exception) { }
        try { ex?.release() } catch (x: Exception) { }
      }
    }.also { it.start() } }
    val total = Math.max(1.0, durUs / 1e6 * OUT_RATE)
    var lastP = 0L
    for (t in ths) {
      while (t.isAlive) {
        t.join(300)
        val now = System.currentTimeMillis()
        if (now - lastP > 700) { lastP = now; val s = parts.sumOf { it.done }; onProgress(Math.min(0.999, s / total), s / 16000.0) }
      }
    }
    parts.firstOrNull { it.err != null && it.err?.message != "abort" }?.let { throw IllegalStateException("الفك بالتوازي: " + (it.err?.message ?: "")) }
    parts.firstOrNull { it.err != null }?.let { throw IllegalStateException("الفك بالتوازي اتلغى") }
    // 3) فحص التوصيل: نهاية كل جزء = بداية اللي بعده بالظبط
    for (k in 0 until K - 1) {
      if (parts[k].endA != parts[k + 1].startA || parts[k].endJ != parts[k + 1].startJ) throw IllegalStateException("حدود الأجزاء مش متطابقة عند الجزء " + (k + 1))
    }
    val n = parts.last().endJ
    RandomAccessFile(outPath, "rw").use { it.setLength(n * 2) }
    var sum = 0.0; var mn = 0.0; var mx = 0.0
    for (pt in parts) { sum += pt.sum; if (pt.mn < mn) mn = pt.mn; if (pt.mx > mx) mx = pt.mx }
    onProgress(1.0, n / 16000.0)
    return mapOf("n" to n.toDouble(), "sum" to sum, "mn" to mn, "mx" to mx, "parts" to K.toDouble(), "why" to "")
  }

  private fun decodeSeq(srcPath: String, outPath: String, nt: Int, onProgress: (Double, Double) -> Unit): Map<String, Any> {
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
