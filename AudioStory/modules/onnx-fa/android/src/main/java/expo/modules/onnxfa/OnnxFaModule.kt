package expo.modules.onnxfa

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.util.Base64
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest

// تشغيل موديل المحاذاة (MMS) مباشرة على الموبايل بـ ONNX Runtime — بيت واحد في المرة، في الخلفية
class OnnxFaModule : Module() {
  // الموديل محفوظ على مستوى العملية كلها: لو الصفحة/التطبيق اتفتح تاني والعملية لسه عايشة ⇒ مابيتحملش من جديد
  companion object {
    @Volatile var session: OrtSession? = null
    var loadedPath: String? = null
    var loadedThreads = 0
    var loadedEp = "cpu"     // اللي اتطلب
    var activeEp = "cpu"     // اللي شغال فعلاً
    var epError = ""
    val lock = Any()

    fun newOpts(threads: Int): OrtSession.SessionOptions {
      val opts = OrtSession.SessionOptions()
      opts.setIntraOpNumThreads(threads)
      opts.setInterOpNumThreads(1)
      opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
      try { opts.addConfigEntry("session.intra_op.allow_spinning", "0") } catch (e: Exception) { }
      return opts
    }

    // بيفتح الموديل على NNAPI لو اتطلب، ولو NNAPI فشل ⇒ CPU (نفس إعدادات load القديمة بالظبط)
    fun openSession(path: String, threads: Int, ep: String): Map<String, Any> {
      val abs = File(path.removePrefix("file://")).absolutePath
      val want = if (ep == "nnapi") "nnapi" else "cpu"
      val cur = session
      if (cur != null && loadedPath == abs && loadedThreads == threads && loadedEp == want) {
        return mapOf("inputs" to cur.inputNames.toList(), "outputs" to cur.outputNames.toList(), "reused" to true, "ep" to activeEp, "epError" to epError)
      }
      session?.close()
      session = null
      loadedPath = null
      val env = OrtEnvironment.getEnvironment()
      var s: OrtSession? = null
      var used = "cpu"
      var err = ""
      if (want == "nnapi") {
        try {
          val o = newOpts(threads)
          o.addNnapi(java.util.EnumSet.of(ai.onnxruntime.providers.NNAPIFlags.USE_FP16))
          s = env.createSession(abs, o)
          used = "nnapi"
        } catch (e: Throwable) { err = e.message ?: e.toString(); s = null }
      }
      if (s == null) s = env.createSession(abs, newOpts(threads))
      session = s
      loadedPath = abs
      loadedThreads = threads
      loadedEp = want
      activeEp = used
      epError = err
      return mapOf("inputs" to s!!.inputNames.toList(), "outputs" to s.outputNames.toList(), "reused" to false, "ep" to used, "epError" to err)
    }
  }

  override fun definition() = ModuleDefinition {
    Name("OnnxFa")

    // الذاكرة الفاضية وعدد الأنوية (عشان نقرر نشغّل الموديل الكبير ولا لأ)
    AsyncFunction("memInfo") {
      val ctx = appContext.reactContext
      val mi = ActivityManager.MemoryInfo()
      val am = ctx?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      am?.getMemoryInfo(mi)
      mapOf(
        "availMB" to (mi.availMem / 1048576.0),
        "totalMB" to (mi.totalMem / 1048576.0),
        "low" to mi.lowMemory,
        "cores" to Runtime.getRuntime().availableProcessors()
      )
    }

    // بصمة الملف للتأكد إن التنزيل كامل وسليم
    AsyncFunction("sha256") { path: String ->
      val md = MessageDigest.getInstance("SHA-256")
      FileInputStream(File(path.removePrefix("file://"))).use { input ->
        val buf = ByteArray(1 shl 20)
        while (true) {
          val n = input.read(buf)
          if (n <= 0) break
          md.update(buf, 0, n)
        }
      }
      md.digest().joinToString("") { b -> String.format("%02x", b) }
    }

    // 5.4.0 «وضع NPU»: نفس الموديل بس على NNAPI (معالج الذكاء الاصطناعي) — ولو فشل يرجع لـ CPU لوحده
    AsyncFunction("loadEp") { path: String, threads: Int, ep: String ->
      synchronized(lock) { openSession(path, threads, ep) }
    }

    AsyncFunction("load") { path: String, threads: Int ->
      synchronized(lock) {
        val abs = File(path.removePrefix("file://")).absolutePath
        val cur = session
        if (cur != null && loadedPath == abs && loadedThreads == threads && loadedEp == "cpu") {
          mapOf<String, Any>("inputs" to cur.inputNames.toList(), "outputs" to cur.outputNames.toList(), "reused" to true)
        } else {
          session?.close()
          session = null
          loadedPath = null
          val env = OrtEnvironment.getEnvironment()
          val opts = OrtSession.SessionOptions()
          opts.setIntraOpNumThreads(threads)
          opts.setInterOpNumThreads(1)
          opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
          try { opts.addConfigEntry("session.intra_op.allow_spinning", "0") } catch (e: Exception) { }
          val s = env.createSession(abs, opts)
          session = s
          loadedPath = abs
          loadedThreads = threads
          loadedEp = "cpu"; activeEp = "cpu"; epError = ""
          mapOf<String, Any>("inputs" to s.inputNames.toList(), "outputs" to s.outputNames.toList(), "reused" to false)
        }
      }
    }

    // b64 = صوت 16kHz mono بصيغة int16 ⇒ يرجّع مخرجات الموديل [T × K] float32 بصيغة base64
    AsyncFunction("run") { b64: String ->
      synchronized(lock) {
        var s = session ?: throw IllegalStateException("model not loaded")
        val raw = Base64.decode(b64, Base64.DEFAULT)
        val sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val n = sb.remaining()
        if (n < 400) throw IllegalArgumentException("audio too short")
        val x = FloatArray(n)
        var mean = 0.0
        for (i in 0 until n) { val v = sb.get(i) / 32768f; x[i] = v; mean += v }
        mean /= n
        var vr = 0.0
        for (i in 0 until n) { val d = x[i] - mean; vr += d * d }
        val sd = Math.sqrt(vr / n + 1e-7)
        for (i in 0 until n) x[i] = ((x[i] - mean) / sd).toFloat()

        val env = OrtEnvironment.getEnvironment()
        val shape = longArrayOf(1L, n.toLong())
        val inName = if (s.inputNames.contains("input_values")) "input_values" else s.inputNames.first { it != "attention_mask" }
        val tIn = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), shape)
        var tMask: OnnxTensor? = null
        val inputs = HashMap<String, OnnxTensor>()
        inputs[inName] = tIn
        if (s.inputNames.contains("attention_mask")) {
          tMask = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { 1L }), shape)
          inputs["attention_mask"] = tMask
        }
        try {
          // NNAPI وقع في التشغيل ⇒ نفس الموديل على CPU ونعيد نفس البيت (من غير ما التطبيق يقع)
          val result = try { s.run(inputs) } catch (e: Throwable) {
            if (activeEp != "nnapi" || loadedPath == null) throw e
            val p = loadedPath!!
            val th = loadedThreads
            session?.close(); session = null; loadedPath = null
            openSession(p, th, "cpu")
            loadedEp = "nnapi"; epError = "NNAPI run: " + (e.message ?: e.toString())
            s = session!!
            s.run(inputs)
          }
          result.use { res ->
            val out = res.get(0) as OnnxTensor
            val shp = out.info.shape
            val fb = out.floatBuffer
            val bb = ByteBuffer.allocate(fb.remaining() * 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.asFloatBuffer().put(fb)
            mapOf(
              "ep" to activeEp,
              "b64" to Base64.encodeToString(bb.array(), Base64.NO_WRAP),
              "T" to shp[shp.size - 2].toInt(),
              "K" to shp[shp.size - 1].toInt()
            )
          }
        } finally {
          tIn.close()
          tMask?.close()
        }
      }
    }

    // نشيل الموديل من الذاكرة أول ما المحاذاة تخلص
    AsyncFunction("unload") {
      synchronized(lock) {
        session?.close()
        session = null
        loadedPath = null
        loadedEp = "cpu"; activeEp = "cpu"; epError = ""
      }
      true
    }
  }
}
