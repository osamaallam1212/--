package expo.modules.onnxfa

import android.content.Context
import org.json.JSONObject
import java.io.File

// 5.4.0: موديل المحاذاة على الـ GPU (ncnn + Vulkan).
// حماية من الكراش: قبل أي شغل على الـ GPU بنسجّل علامة «شغال»، وبنشيلها بعده.
// لو التطبيق اتقفل فجأة والعلامة موجودة ⇒ المرة الجاية الـ GPU بيتقفل تلقائياً ونرجع للـ CPU بإشعار
// (لحد ما المستخدم يجرّب تاني من «اختبار المعالجات»).
object GpuFa {
  @JvmStatic external fun nInfo(): String
  @JvmStatic external fun nLoad(param: String, bin: String, gpu: Boolean, threads: Int, fp16: Boolean): Long
  @JvmStatic external fun nRun(h: Long, x: FloatArray): FloatArray
  @JvmStatic external fun nFree(h: Long)

  private const val PREFS = "asgpu"
  @Volatile private var libOk: Boolean? = null
  var libErr = ""
  @Volatile var handle = 0L
  var loadedParam: String? = null
  var loadedGpu = false
  var loadedFp16 = false
  var loadedBin: String? = null
  @Volatile var fp16Bad = false // دقة 16 طلّعت أرقام بايظة مرة ⇒ نفضل على 32 لحد ما التطبيق يتقفل

  fun lib(): Boolean {
    libOk?.let { return it }
    val ok = try { System.loadLibrary("asgpu"); true } catch (e: Throwable) { libErr = e.message ?: e.toString(); false }
    libOk = ok
    return ok
  }

  private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  // لو آخر مرة التطبيق وقع والـ GPU شغال ⇒ نقفل الـ GPU (ونرجّع السبب)
  // مرة واحدة ممكن تكون المستخدم قفل التطبيق أو أندرويد قفله في الخلفية — مرتين ورا بعض من غير ولا تشغيل ناجح ⇒ الـ GPU هو السبب
  @Volatile private var checked = false
  fun crashBlock(ctx: Context): String {
    val p = prefs(ctx)
    if (!checked) {
      checked = true
      if (p.getBoolean("inflight", false)) {
        val n = p.getInt("crashes", 0) + 1
        val e = p.edit().putBoolean("inflight", false).putInt("crashes", n)
        if (n >= 2) e.putString("blocked", "التطبيق اتقفل فجأة مرتين وهو شغال على الـ GPU (" + p.getString("stage", "") + ")")
        e.commit()
      }
    }
    return p.getString("blocked", "") ?: ""
  }

  fun unblock(ctx: Context) { prefs(ctx).edit().remove("blocked").putInt("crashes", 0).putBoolean("inflight", false).apply() }

  fun <T> guarded(ctx: Context, stage: String, f: () -> T): T {
    val p = prefs(ctx)
    crashBlock(ctx)
    p.edit().putBoolean("inflight", true).putString("stage", stage).commit()
    var ok = false
    try { val r = f(); ok = true; return r } finally {
      val e = p.edit().putBoolean("inflight", false)
      if (ok && stage == "run") e.putInt("crashes", 0)
      e.apply()
    }
  }

  fun info(ctx: Context): Map<String, Any?> {
    val m = HashMap<String, Any?>()
    m["lib"] = lib()
    if (!lib()) { m["error"] = "مكتبة الـ GPU مش موجودة في النسخة دي ($libErr)"; m["available"] = false; return m }
    try {
      val j = JSONObject(guarded(ctx, "info") { nInfo() })
      val it = j.keys()
      while (it.hasNext()) { val k = it.next(); m[k] = j.get(k) }
    } catch (e: Throwable) { m["error"] = e.message ?: e.toString() }
    val count = (m["count"] as? Number)?.toInt() ?: 0
    val type = (m["type"] as? Number)?.toInt() ?: -1
    m["blocked"] = crashBlock(ctx)
    m["available"] = count > 0 && type != 3 && (m["blocked"] as String).isEmpty()
    if (count > 0 && type == 3) m["error"] = "الـ Vulkan هنا بيشتغل على المعالج نفسه (مش GPU حقيقي)"
    return m
  }

  fun free() {
    val h = handle
    handle = 0L; loadedParam = null
    if (h != 0L) try { nFree(h) } catch (e: Throwable) { }
  }

  // fp16=false ⇒ دقة 32 (مطابق للموديل الأصلي)؛ fp16=true ⇒ دقة 16 (أسرع وأبرد، فرق صغير جداً في الأرقام)
  fun load(ctx: Context, param: String, bin: String, threads: Int, fp16: Boolean = false): Map<String, Any?> {
    if (!lib()) throw IllegalStateException("مكتبة الـ GPU مش موجودة ($libErr)")
    val blocked = crashBlock(ctx)
    if (blocked.isNotEmpty()) throw IllegalStateException(blocked)
    val p = File(param).absolutePath
    if (handle != 0L && loadedParam == p && loadedGpu && loadedFp16 == (fp16 && !fp16Bad)) return mapOf("reused" to true, "ep" to "gpu", "precision" to (if (fp16) "fp16" else "fp32"))
    free()
    if (!File(p).exists() || !File(bin).exists()) throw IllegalStateException("ملفات موديل الـ GPU مش موجودة")
    val inf = JSONObject(guarded(ctx, "info") { nInfo() })
    if (inf.optInt("count", 0) <= 0) throw IllegalStateException("مفيش GPU بيدعم Vulkan في الموبايل ده")
    if (inf.optInt("type", -1) == 3) throw IllegalStateException("الـ Vulkan هنا بيشتغل على المعالج نفسه (مش GPU حقيقي)")
    // fp32 كامل: نتيجة الـ GPU مطابقة للموديل الأصلي (اتجربت: نفس توقيت كل كلمة بالظبط)
    // fp16: لو الكارت مابيدعمهوش ncnn بيشتغل fp32 لوحده ⇒ بنرجّع الدقة اللي اشتغلت فعلاً
    val f16 = fp16 && !fp16Bad && inf.optBoolean("fp16storage", false)
    val t0 = System.currentTimeMillis()
    val h = guarded(ctx, "load") { nLoad(p, File(bin).absolutePath, true, threads, f16) }
    handle = h; loadedParam = p; loadedGpu = true; loadedFp16 = f16; loadedBin = File(bin).absolutePath
    return mapOf("reused" to false, "ep" to "gpu", "gpuName" to inf.optString("name"), "precision" to (if (f16) "fp16" else "fp32"), "fp16Asked" to fp16, "loadMs" to (System.currentTimeMillis() - t0).toDouble())
  }

  // x = صوت مطبّع ⇒ Pair(T,K) + logits
  fun run(ctx: Context, x: FloatArray): Triple<Int, Int, FloatArray> {
    val h = handle
    if (h == 0L) throw IllegalStateException("موديل الـ GPU مش محمّل")
    val r = guarded(ctx, "run") { nRun(h, x) }
    val T = r[0].toInt(); val K = r[1].toInt()
    if (T <= 0 || K <= 0 || r.size != 2 + T * K) throw IllegalStateException("مخرجات الـ GPU شكلها غلط")
    if (loadedFp16) { var i = 2; while (i < r.size) { val v = r[i]; if (v.isNaN() || v.isInfinite()) throw IllegalStateException("دقة 16 طلّعت أرقام بايظة على الكارت ده"); i += 7 } }
    return Triple(T, K, r.copyOfRange(2, r.size))
  }
}
