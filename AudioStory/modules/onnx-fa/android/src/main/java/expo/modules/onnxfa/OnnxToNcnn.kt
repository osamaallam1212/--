package expo.modules.onnxfa

import android.content.Context
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

// 5.4.0: بيعمل نسخة الـ GPU (ncnn) من نفس ملف الموديل اللي اتنزّل للـ CPU (ONNX int8) — جوه الموبايل، من غير أي تنزيل زيادة.
// الوصفة (assets/asgpu/<model>.json) بتقول كل مصفوفة أوزان في ملف ncnn جاية من أنهي مصفوفة في ONNX:
//  • مصفوفة عادية (float32) ⇒ تتكتب fp16 أو float32 زي ما هي
//  • أوزان مضغوطة 8-bit ⇒ بتتفك بنفس معادلة ONNX Runtime بالظبط وتتكتب fp16 (مقلوبة [N×K])
// في الآخر بنقارن بصمة الملف الناتج (SHA-256) بالبصمة المتوقعة: لو مختلفة ⇒ الملف بيتمسح ومايتستخدمش.
object OnnxToNcnn {
  private const val FP16_TAG = 0x01306B47

  class T(val type: Int, val dims: LongArray, val off: Long, val len: Long, val enc: Int) // enc: 0 raw، 1 float_data packed، 2 int32_data packed
  { fun count(): Long { var n = 1L; for (d in dims) n *= d; return n } }

  // ─── قارئ protobuf صغير (كفاية لـ ModelProto/GraphProto/TensorProto/NodeProto) ───
  private class PB(val b: MappedByteBuffer, var p: Long, val end: Long) {
    fun more() = p < end
    fun byteAt(i: Long): Int = b.get(i.toInt()).toInt() and 0xff
    fun varint(): Long {
      var r = 0L; var s = 0
      while (true) { val c = byteAt(p++); r = r or ((c and 0x7f).toLong() shl s); if (c and 0x80 == 0) break; s += 7 }
      return r
    }
    fun skip(wt: Int) {
      when (wt) {
        0 -> varint()
        1 -> p += 8
        2 -> { val l = varint(); p += l }
        5 -> p += 4
        else -> throw IllegalStateException("protobuf wire type $wt")
      }
    }
    fun str(len: Long): String { val a = ByteArray(len.toInt()); for (i in 0 until len.toInt()) a[i] = b.get((p + i).toInt()); return String(a, Charsets.UTF_8) }
  }

  private fun readTensor(b: MappedByteBuffer, start: Long, end: Long): Pair<String, T> {
    val r = PB(b, start, end)
    var name = ""; var type = 0; val dims = ArrayList<Long>(); var off = -1L; var len = 0L; var enc = 0
    while (r.more()) {
      val key = r.varint(); val f = (key shr 3).toInt(); val wt = (key and 7).toInt()
      when {
        f == 1 && wt == 0 -> dims.add(r.varint())
        f == 1 && wt == 2 -> { val l = r.varint(); val e = r.p + l; while (r.p < e) dims.add(r.varint()) }
        f == 2 && wt == 0 -> type = r.varint().toInt()
        f == 8 && wt == 2 -> { val l = r.varint(); name = r.str(l); r.p += l }
        f == 9 && wt == 2 -> { val l = r.varint(); off = r.p; len = l; enc = 0; r.p += l }
        f == 4 && wt == 2 -> { val l = r.varint(); off = r.p; len = l; enc = 1; r.p += l }
        f == 5 && wt == 2 -> { val l = r.varint(); off = r.p; len = l; enc = 2; r.p += l }
        f == 14 && wt == 0 -> { if (r.varint() == 1L) throw IllegalStateException("external data not supported") }
        else -> r.skip(wt)
      }
    }
    return name to T(type, dims.toLongArray(), off, len, enc)
  }

  // كل المصفوفات الثابتة: initializers + نواتج عُقد Constant
  private fun index(b: MappedByteBuffer, size: Long): HashMap<String, T> {
    val out = HashMap<String, T>()
    val top = PB(b, 0, size)
    while (top.more()) {
      val key = top.varint(); val f = (key shr 3).toInt(); val wt = (key and 7).toInt()
      if (f == 7 && wt == 2) {
        val gl = top.varint(); val g = PB(b, top.p, top.p + gl); top.p += gl
        while (g.more()) {
          val k2 = g.varint(); val f2 = (k2 shr 3).toInt(); val w2 = (k2 and 7).toInt()
          if (f2 == 5 && w2 == 2) {
            val l = g.varint(); val (n, t) = readTensor(b, g.p, g.p + l); g.p += l; out[n] = t
          } else if (f2 == 1 && w2 == 2) {
            val l = g.varint(); val nEnd = g.p + l
            val nd = PB(b, g.p, nEnd); g.p = nEnd
            val outs = ArrayList<String>(); var op = ""; var tens: T? = null
            while (nd.more()) {
              val k3 = nd.varint(); val f3 = (k3 shr 3).toInt(); val w3 = (k3 and 7).toInt()
              if (f3 == 2 && w3 == 2) { val sl = nd.varint(); outs.add(nd.str(sl)); nd.p += sl }
              else if (f3 == 4 && w3 == 2) { val sl = nd.varint(); op = nd.str(sl); nd.p += sl }
              else if (f3 == 5 && w3 == 2) {
                val al = nd.varint(); val at = PB(b, nd.p, nd.p + al); nd.p += al
                var an = ""; var tt: T? = null
                while (at.more()) {
                  val k4 = at.varint(); val f4 = (k4 shr 3).toInt(); val w4 = (k4 and 7).toInt()
                  if (f4 == 1 && w4 == 2) { val sl = at.varint(); an = at.str(sl); at.p += sl }
                  else if (f4 == 5 && w4 == 2) { val tl = at.varint(); tt = readTensor(b, at.p, at.p + tl).second; at.p += tl }
                  else at.skip(w4)
                }
                if (an == "value" && tt != null) tens = tt
              } else nd.skip(w3)
            }
            if (op == "Constant" && tens != null && outs.isNotEmpty()) out[outs[0]] = tens
          } else g.skip(w2)
        }
      } else top.skip(wt)
    }
    return out
  }

  // قيم المصفوفة كـ float (FLOAT/FLOAT16/UINT8/INT8)
  private fun floats(b: MappedByteBuffer, t: T): FloatArray {
    val n = t.count().toInt()
    val a = FloatArray(n)
    if (t.enc == 0) {
      val bb = b.duplicate().order(ByteOrder.LITTLE_ENDIAN); bb.position(t.off.toInt())
      when (t.type) {
        1 -> { val fb = bb.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); fb.get(a) }
        10 -> { val sb = bb.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); for (i in 0 until n) a[i] = halfToFloat(sb.get(i).toInt() and 0xffff) }
        2 -> for (i in 0 until n) a[i] = (b.get((t.off + i).toInt()).toInt() and 0xff).toFloat()
        3 -> for (i in 0 until n) a[i] = b.get((t.off + i).toInt()).toFloat()
        else -> throw IllegalStateException("tensor type ${t.type}")
      }
    } else if (t.enc == 1) {
      val bb = b.duplicate(); bb.position(t.off.toInt())
      val fb = bb.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); fb.get(a)
    } else {
      val r = PB(b, t.off, t.off + t.len); var i = 0
      while (r.more() && i < n) { val v = r.varint().toInt(); a[i++] = if (t.type == 3) v.toByte().toFloat() else if (t.type == 10) halfToFloat(v and 0xffff) else v.toFloat() }
    }
    return a
  }

  // تحويل float32 ⇒ float16 بتقريب لأقرب زوجي (نفس numpy بالظبط)
  fun floatToHalf(f: Float): Int {
    val x = java.lang.Float.floatToRawIntBits(f)
    val sign = (x ushr 16) and 0x8000
    val e = (x ushr 23) and 0xff
    var m = x and 0x7fffff
    if (e == 0xff) return sign or 0x7c00 or (if (m != 0) 0x200 or (m ushr 13) else 0)
    val ue = e - 127 + 15
    if (ue >= 0x1f) return sign or 0x7c00
    if (ue <= 0) {
      if (ue < -10) return sign
      m = m or 0x800000
      val shift = 14 - ue
      var h = m ushr shift
      val rem = m and ((1 shl shift) - 1)
      val half = 1 shl (shift - 1)
      if (rem > half || (rem == half && (h and 1) == 1)) h++
      return sign or h
    }
    var h = (ue shl 10) or (m ushr 13)
    val rem = m and 0x1fff
    if (rem > 0x1000 || (rem == 0x1000 && (h and 1) == 1)) h++
    return sign or h
  }

  fun halfToFloat(h: Int): Float {
    val s = (h and 0x8000) shl 16; val e = (h ushr 10) and 0x1f; val m = h and 0x3ff
    if (e == 0) { if (m == 0) return java.lang.Float.intBitsToFloat(s); return (if (s != 0) -1f else 1f) * m * (1f / 16777216f) }
    if (e == 31) return java.lang.Float.intBitsToFloat(s or 0x7f800000 or (m shl 13))
    return java.lang.Float.intBitsToFloat(s or ((e - 15 + 127) shl 23) or (m shl 13))
  }

  private class Out(f: File) {
    val os = BufferedOutputStream(FileOutputStream(f), 1 shl 20)
    val md: MessageDigest = MessageDigest.getInstance("SHA-256")
    val buf = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
    fun flush() { if (buf.position() > 0) { os.write(buf.array(), 0, buf.position()); md.update(buf.array(), 0, buf.position()); buf.clear() } }
    fun i32(v: Int) { if (buf.remaining() < 4) flush(); buf.putInt(v) }
    fun f32(v: Float) { if (buf.remaining() < 4) flush(); buf.putFloat(v) }
    fun h16(v: Float) { if (buf.remaining() < 2) flush(); buf.putShort(floatToHalf(v).toShort()) }
    fun pad(n: Int) { for (i in 0 until n) { if (buf.remaining() < 1) flush(); buf.put(0) } }
    fun close(): String { flush(); os.flush(); os.close(); return md.digest().joinToString("") { String.format("%02x", it) } }
  }

  fun recipe(ctx: Context, model: String): JSONObject {
    val s = ctx.assets.open("asgpu/$model.json").use { it.readBytes().toString(Charsets.UTF_8) }
    return JSONObject(s)
  }

  // يحضّر ملفات الـ GPU جنب ملف ONNX لو مش موجودة (مرة واحدة بس) ⇒ يرجّع مساراتهم
  fun prepare(ctx: Context, onnxPath: String, model: String, progress: ((Double) -> Unit)? = null): Map<String, Any?> {
    val onnx = File(onnxPath.removePrefix("file://"))
    if (!onnx.exists()) throw IllegalStateException("ملف الموديل (ONNX) مش موجود")
    val R = recipe(ctx, model)
    val dir = onnx.parentFile!!
    val param = File(dir, "gpu.param"); val bin = File(dir, "gpu.bin"); val ok = File(dir, "gpu.ok")
    val want = R.getString("binSha256")
    if (param.exists() && bin.exists() && ok.exists() && ok.readText().trim() == want && bin.length() == R.getLong("binSize")) {
      return mapOf("param" to param.absolutePath, "bin" to bin.absolutePath, "made" to false)
    }
    ok.delete(); bin.delete()
    val need = R.getLong("binSize") + (50L shl 20)
    val free = try { StatFs(dir.absolutePath).availableBytes } catch (e: Throwable) { Long.MAX_VALUE }
    if (free < need) throw IllegalStateException("المساحة الفاضية مش كفاية لنسخة الـ GPU (محتاج ~" + (need shr 20) + "MB، فاضي " + (free shr 20) + "MB)")
    ctx.assets.open("asgpu/$model.param").use { inp -> FileOutputStream(param).use { inp.copyTo(it) } }
    val tmp = File(dir, "gpu.bin.part")
    RandomAccessFile(onnx, "r").use { raf ->
      val ch = raf.channel
      val size = ch.size()
      if (size > Int.MAX_VALUE) throw IllegalStateException("ملف الموديل أكبر من اللازم")
      val mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, size)
      val idx = index(mb, size)
      val spec = R.getJSONObject("spec")
      val f32 = R.optString("precision", "fp16") == "fp32" // fp32 ⇒ المصفوفات اللي كانت fp16 بتتكتب float32 (بعلامة 0)
      val ents: JSONArray = R.getJSONArray("entries")
      val o = Out(tmp)
      try {
        for (i in 0 until ents.length()) {
          val e = ents.getJSONArray(i)
          val src = e.getString(0); val dt = e.getString(1); val n = e.getLong(2)
          if (spec.has(src)) {
            // أوزان مضغوطة ⇒ [N×K] fp16
            val sp = spec.getJSONObject(src)
            val K = sp.getInt("K"); val N = sp.getInt("N")
            if (n != K.toLong() * N) throw IllegalStateException("size mismatch $src")
            o.i32(if (f32) 0 else FP16_TAG)
            val put: (Float) -> Unit = if (f32) { v -> o.f32(v) } else { v -> o.h16(v) }
            if (sp.getString("op") == "nbits") {
              val bs = sp.getInt("bs"); val nb = (K + bs - 1) / bs
              val qt = idx[sp.getString("q")] ?: throw IllegalStateException("missing ${sp.getString("q")}")
              val sc = floats(mb, idx[sp.getString("s")] ?: throw IllegalStateException("missing scales"))
              val zpName = sp.optString("zp", "")
              val zp = if (zpName.isNotEmpty()) floats(mb, idx[zpName] ?: throw IllegalStateException("missing zp")) else null
              if (qt.enc != 0 || qt.type != 2) throw IllegalStateException("unexpected q tensor")
              val row = ByteArray(nb * bs)
              val qb = mb.duplicate()
              for (r in 0 until N) {
                qb.position((qt.off + r.toLong() * nb * bs).toInt()); qb.get(row)
                for (k in 0 until K) {
                  val blk = k / bs
                  val z = if (zp != null) zp[r * nb + blk] else 128f
                  put(((row[k].toInt() and 0xff).toFloat() - z) * sc[r * nb + blk])
                }
              }
            } else {
              val qt = idx[sp.getString("q")] ?: throw IllegalStateException("missing q")
              val z = floats(mb, idx[sp.getString("zp")] ?: throw IllegalStateException("missing zp"))
              val s = floats(mb, idx[sp.getString("s")] ?: throw IllegalStateException("missing scale"))
              val q = floats(mb, qt) // [K×N]
              for (r in 0 until N) for (k in 0 until K) put((q[k * N + r] - z[r]) * s[r])
            }
            if (!f32 && (n * 2) % 4 != 0L) o.pad(2)
          } else {
            val t = idx[src] ?: throw IllegalStateException("missing $src")
            val a = floats(mb, t)
            if (a.size.toLong() != n) throw IllegalStateException("size mismatch $src")
            if (dt == "fp16" && f32) { o.i32(0); for (v in a) o.f32(v) }
            else if (dt == "fp16") { o.i32(FP16_TAG); for (v in a) o.h16(v); if ((n * 2) % 4 != 0L) o.pad(2) }
            else for (v in a) o.f32(v)
          }
          progress?.invoke((i + 1).toDouble() / ents.length())
        }
      } catch (e: Throwable) { try { o.close() } catch (e2: Throwable) { }; tmp.delete(); throw e }
      val sha = o.close()
      if (sha != want) { tmp.delete(); throw IllegalStateException("نسخة الـ GPU طلعت مختلفة عن المتوقع (بصمة $sha)") }
    }
    if (!tmp.renameTo(bin)) { tmp.delete(); throw IllegalStateException("مقدرتش أحفظ نسخة الـ GPU") }
    ok.writeText(want)
    return mapOf("param" to param.absolutePath, "bin" to bin.absolutePath, "made" to true)
  }
}
