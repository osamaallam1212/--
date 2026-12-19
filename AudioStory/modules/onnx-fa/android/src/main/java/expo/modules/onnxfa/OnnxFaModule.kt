package expo.modules.onnxfa

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.util.Base64
import expo.modules.kotlin.Promise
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
    var onnxPath: String? = null   // 5.4.0: نسخة ONNX للرجوع للـ CPU لو الـ GPU وقع
    var loadedStrict = false
    val lock = Any()

    // تطبيع الصوت (متوسط صفر وتباين واحد) — نفس اللي بيتعمل للـ CPU بالظبط
    fun normalize(b64: String): FloatArray {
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
      return x
    }

    fun outMap(T: Int, K: Int, data: FloatArray): Map<String, Any> {
      val bb = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
      bb.asFloatBuffer().put(data)
      return mapOf("ep" to activeEp, "epError" to epError, "b64" to Base64.encodeToString(bb.array(), Base64.NO_WRAP), "T" to T, "K" to K)
    }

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
      // "nnapi-strict": الموديل كله لازم يشتغل على الـ NPU (من غير ما أجزاء منه ترجع للـ CPU في السر) — لو مش ممكن ⇒ فشل واضح
      val strict = ep == "nnapi-strict"
      val want = if (ep == "nnapi" || strict) "nnapi" else "cpu"
      val cur = session
      if (cur != null && loadedPath == abs && loadedThreads == threads && loadedEp == want && loadedStrict == strict && activeEp == want) {
        return mapOf("inputs" to cur.inputNames.toList(), "outputs" to cur.outputNames.toList(), "reused" to true, "ep" to activeEp, "epError" to epError)
      }
      session?.close()
      session = null
      loadedPath = null
      GpuFa.free()
      val env = OrtEnvironment.getEnvironment()
      var s: OrtSession? = null
      var used = "cpu"
      var err = ""
      if (want == "nnapi") {
        try {
          val o = newOpts(threads)
          if (strict) {
            o.addConfigEntry("session.disable_cpu_ep_fallback", "1")
            o.addNnapi(java.util.EnumSet.of(ai.onnxruntime.providers.NNAPIFlags.USE_FP16, ai.onnxruntime.providers.NNAPIFlags.CPU_DISABLED))
          } else o.addNnapi(java.util.EnumSet.of(ai.onnxruntime.providers.NNAPIFlags.USE_FP16))
          s = env.createSession(abs, o)
          used = "nnapi"
        } catch (e: Throwable) { err = e.message ?: e.toString(); s = null }
      }
      if (s == null) s = env.createSession(abs, newOpts(threads))
      session = s
      loadedPath = abs
      loadedThreads = threads
      loadedEp = want
      loadedStrict = strict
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

    // 5.4.0: معلومات الـ GPU (Vulkan) — ومقفول ولا لأ بسبب كراش قبل كده
    AsyncFunction("gpuInfo") {
      val c = appContext.reactContext ?: throw IllegalStateException("no context")
      GpuFa.info(c)
    }

    // 5.4.0: تحضير نسخة الـ GPU من ملف ONNX اللي اتنزّل (مرة واحدة بس، جوه الموبايل) — في thread منفصل
    AsyncFunction("gpuPrepare") { onnx: String, model: String, promise: Promise ->
      val c = appContext.reactContext
      if (c == null) { promise.reject("ERR", "no context", null); return@AsyncFunction }
      Thread {
        try { promise.resolve(OnnxToNcnn.prepare(c, onnx, if (model == "ar") "ar" else "mms")) }
        catch (e: Throwable) { promise.reject("ERR_GPU_PREP", e.message ?: e.toString(), e) }
      }.start()
    }

    // «اختبار المعالجات» بيفتح الـ GPU تاني لو كان اتقفل بسبب كراش
    AsyncFunction("gpuUnblock") {
      val c = appContext.reactContext ?: throw IllegalStateException("no context")
      GpuFa.unblock(c); true
    }

    // 5.4.0: الموديل على الـ GPU (ncnn + Vulkan). لو فشل لأي سبب ⇒ نفس الموديل (ONNX) على CPU، والسبب بيرجع في epError
    AsyncFunction("loadGpu") { param: String, bin: String, onnx: String, threads: Int, fp16: Boolean ->
      synchronized(lock) {
        val c = appContext.reactContext ?: throw IllegalStateException("no context")
        val abs = File(onnx.removePrefix("file://")).absolutePath
        if (GpuFa.handle != 0L && activeEp == "gpu" && onnxPath == abs && (GpuFa.loadedFp16 == fp16 || (fp16 && GpuFa.fp16Bad))) {
          mapOf<String, Any?>("reused" to true, "ep" to "gpu", "epError" to "", "precision" to (if (fp16) "fp16" else "fp32"))
        } else {
          session?.close(); session = null; loadedPath = null
          var err = ""
          var extra: Map<String, Any?> = emptyMap()
          // تجربة سريعة (ثانيتين صوت) عشان نتأكد إن الـ GPU بيطلّع أرقام سليمة قبل ما نعتمد عليه
          val probe = FloatArray(32000) { i -> (Math.sin(i * 0.05) * 0.5 + Math.sin(i * 0.013) * 0.3).toFloat() }
          var f16err = ""
          try {
            extra = GpuFa.load(c, param.removePrefix("file://"), bin.removePrefix("file://"), threads, fp16)
            GpuFa.run(c, probe)
          } catch (e: Throwable) {
            err = e.message ?: e.toString()
            GpuFa.free()
          }
          // دقة 16 فشلت ⇒ نفس الـ GPU بدقة 32 (مش CPU)
          if (err.isNotEmpty() && fp16 && GpuFa.crashBlock(c).isEmpty()) {
            f16err = err; err = ""; GpuFa.fp16Bad = true
            try {
              extra = GpuFa.load(c, param.removePrefix("file://"), bin.removePrefix("file://"), threads, false) + mapOf("fp16Error" to f16err)
              GpuFa.run(c, probe)
            } catch (e: Throwable) { err = e.message ?: e.toString(); GpuFa.free() }
          }
          onnxPath = abs
          if (err.isEmpty()) {
            loadedEp = "gpu"; activeEp = "gpu"; epError = ""; loadedThreads = threads
            mapOf<String, Any?>("reused" to false, "ep" to "gpu", "epError" to "") + extra
          } else {
            val r = openSession(abs, threads, "cpu")
            loadedEp = "gpu"; epError = "GPU: $err"
            r + mapOf("ep" to "cpu", "epError" to epError)
          }
        }
      }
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
          GpuFa.free()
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
        val x = normalize(b64)
        val n = x.size
        // 5.4.0: على الـ GPU — ولو وقع ⇒ نفس البيت على CPU (ONNX) والسبب يرجع في epError (الصفحة بتطلّع إشعار)
        if (activeEp == "gpu" && GpuFa.handle != 0L) {
          val c = appContext.reactContext
          try {
            if (c == null) throw IllegalStateException("no context")
            val (T, K, data) = GpuFa.run(c, x)
            return@AsyncFunction outMap(T, K, data)
          } catch (e: Throwable) {
            // دقة 16 طلّعت أرقام بايظة في النص ⇒ نفس الكارت بدقة 32 ونعيد نفس الحتة
            if (GpuFa.loadedFp16 && c != null && GpuFa.crashBlock(c).isEmpty()) {
              val pp = GpuFa.loadedParam; val bb = GpuFa.loadedBin
              GpuFa.free(); GpuFa.fp16Bad = true
              if (pp != null && bb != null) {
                try {
                  GpuFa.load(c, pp, bb, if (loadedThreads > 0) loadedThreads else 4, false)
                  val (T, K, data) = GpuFa.run(c, x)
                  return@AsyncFunction outMap(T, K, data) + mapOf("fp16Error" to (e.message ?: e.toString()))
                } catch (e2: Throwable) { }
              }
            }
            GpuFa.free()
            val p = onnxPath ?: throw e
            openSession(p, if (loadedThreads > 0) loadedThreads else 4, "cpu")
            loadedEp = "gpu"; epError = "GPU run: " + (e.message ?: e.toString())
          }
        }
        var s = session ?: throw IllegalStateException("model not loaded")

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
              "epError" to epError,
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
        GpuFa.free()
        onnxPath = null
        loadedEp = "cpu"; activeEp = "cpu"; epError = ""
      }
      true
    }
  }
}
