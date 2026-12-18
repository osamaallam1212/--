// 5.4.0: تشغيل موديل المحاذاة (wav2vec2 CTC: MMS / العربي الكبير) على الـ GPU بـ ncnn + Vulkan.
// الدخل: صوت 16kHz بعد التطبيع (float32). الخرج: [T × K] logits float32 (نفس مخرجات ONNX Runtime).
// الجزء الأساسي (as_*) مفصول عن JNI عشان يتجرّب على الكمبيوتر بنفس الكود بالظبط.
#include <string>
#include <vector>
#include <cstring>
#include <cstdint>
#if AS_NCNN
#include "net.h"
#include "gpu.h"
#endif

#ifndef AS_HOST_TEST
#include <jni.h>
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "asgpu", __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#endif

static std::string esc(const std::string& s) {
  std::string o;
  for (char ch : s) {
    if (ch == '"' || ch == '\\') o += '\\';
    if ((unsigned char)ch >= 0x20) o += ch;
  }
  return o;
}

#if AS_NCNN
struct Model {
  ncnn::Net net;
  bool gpu = false;
};
#else
struct Model { bool gpu = false; };
#endif

// معلومات الـ GPU (JSON): فيه Vulkan؟ اسم الكارت، نوعه، دعم fp16
static std::string as_info() {
#if AS_NCNN
  std::string j = "{\"built\":true";
  int n = ncnn::get_gpu_count();
  j += ",\"count\":" + std::to_string(n);
  if (n > 0) {
    int d = ncnn::get_default_gpu_index();
    const ncnn::GpuInfo& g = ncnn::get_gpu_info(d);
    j += ",\"index\":" + std::to_string(d);
    j += ",\"name\":\"" + esc(g.device_name()) + "\"";
    j += ",\"type\":" + std::to_string(g.type());  // 0 منفصل، 1 مدمج، 2 افتراضي، 3 CPU
    j += ",\"api\":" + std::to_string(g.api_version());
    j += ",\"driver\":" + std::to_string(g.driver_version());
    j += ",\"vendor\":" + std::to_string(g.vendor_id());
    j += std::string(",\"fp16storage\":") + (g.support_fp16_storage() ? "true" : "false");
    j += std::string(",\"fp16arith\":") + (g.support_fp16_arithmetic() ? "true" : "false");
    ncnn::VulkanDevice* vd = ncnn::get_gpu_device(d);
    if (vd) j += ",\"heapMB\":" + std::to_string((int)vd->get_heap_budget());
  }
  j += "}";
  return j;
#else
  return "{\"built\":false,\"count\":0}";
#endif
}

// تحميل الموديل: gpu=true ⇒ Vulkan. fp16=false ⇒ كله fp32 (الأدق: مطابق للموديل الأصلي) — ده اللي التطبيق بيستخدمه
static Model* as_load(const std::string& param, const std::string& bin, bool gpu, int threads, bool fp16, std::string& err) {
#if AS_NCNN
  bool useGpu = gpu && ncnn::get_gpu_count() > 0;
  if (gpu && !useGpu) { err = "no Vulkan GPU"; return nullptr; }
  Model* m = new Model();
  m->gpu = useGpu;
  m->net.opt.use_vulkan_compute = useGpu;
  m->net.opt.num_threads = threads > 0 ? threads : 4;
  m->net.opt.use_fp16_packed = fp16;
  m->net.opt.use_fp16_storage = fp16;
  m->net.opt.use_fp16_arithmetic = useGpu && fp16;
  m->net.opt.use_bf16_storage = false;
  m->net.opt.lightmode = true;
  if (useGpu) m->net.set_vulkan_device(ncnn::get_default_gpu_index());
  if (m->net.load_param(param.c_str()) != 0) { delete m; err = "load_param failed"; return nullptr; }
  if (m->net.load_model(bin.c_str()) != 0) { delete m; err = "load_model failed"; return nullptr; }
  LOGI("model loaded gpu=%d", (int)useGpu);
  return m;
#else
  (void)param; (void)bin; (void)gpu; (void)threads; (void)fp16;
  err = "GPU runner not built for this CPU architecture";
  return nullptr;
#endif
}

// تشغيل: x = صوت مطبّع ⇒ r = [T, K, ...logits]
static bool as_run(Model* m, const float* x, int n, std::vector<float>& r, std::string& err) {
#if AS_NCNN
  if (!m) { err = "model not loaded"; return false; }
  ncnn::Mat in(n, (void*)x);
  ncnn::Extractor ex = m->net.create_extractor();
  if (ex.input("in0", in) != 0) { err = "input failed"; return false; }
  ncnn::Mat out;
  if (ex.extract("out0", out) != 0 || out.empty()) { err = "extract failed"; return false; }
  if (out.dims == 3 && out.c != 1) { err = "unexpected output shape"; return false; }
  int T = out.dims == 1 ? 1 : out.h, K = out.w;
  r.assign((size_t)T * K + 2, 0.f);
  r[0] = (float)T;
  r[1] = (float)K;
  for (int t = 0; t < T; t++) {
    const float* row = out.dims == 3 ? out.channel(0).row(t) : (out.dims == 1 ? (const float*)out.data : out.row(t));
    memcpy(&r[2 + (size_t)t * K], row, sizeof(float) * K);
  }
  // فحص سلامة: لو فيه NaN/Inf ⇒ خطأ (عشان نرجع للـ CPU بدل نتيجة بايظة)
  for (size_t i = 2; i < r.size(); i++) {
    float v = r[i];
    if (!(v == v) || v > 1e30f || v < -1e30f) { err = "GPU output has NaN/Inf"; return false; }
  }
  return true;
#else
  (void)m; (void)x; (void)n; (void)r;
  err = "GPU runner not built";
  return false;
#endif
}

static void as_free(Model* m) {
#if AS_NCNN
  if (m) { m->net.clear(); delete m; }
#else
  delete m;
#endif
}

#ifndef AS_HOST_TEST
static void throwJ(JNIEnv* env, const std::string& msg) {
  jclass c = env->FindClass("java/lang/RuntimeException");
  if (c) env->ThrowNew(c, msg.c_str());
}

static std::string jstr(JNIEnv* env, jstring s) {
  if (!s) return "";
  const char* p = env->GetStringUTFChars(s, nullptr);
  std::string r(p ? p : "");
  if (p) env->ReleaseStringUTFChars(s, p);
  return r;
}

extern "C" {

JNIEXPORT jstring JNICALL Java_expo_modules_onnxfa_GpuFa_nInfo(JNIEnv* env, jclass) {
  return env->NewStringUTF(as_info().c_str());
}

JNIEXPORT jlong JNICALL Java_expo_modules_onnxfa_GpuFa_nLoad(JNIEnv* env, jclass, jstring jparam, jstring jbin, jboolean gpu, jint threads, jboolean fp16) {
  std::string err;
  Model* m = as_load(jstr(env, jparam), jstr(env, jbin), gpu, threads, fp16, err);
  if (!m) { throwJ(env, err); return 0; }
  return (jlong)(intptr_t)m;
}

JNIEXPORT jfloatArray JNICALL Java_expo_modules_onnxfa_GpuFa_nRun(JNIEnv* env, jclass, jlong h, jfloatArray jx) {
  Model* m = (Model*)(intptr_t)h;
  jsize n = env->GetArrayLength(jx);
  std::vector<float> x(n);
  env->GetFloatArrayRegion(jx, 0, n, x.data());
  std::vector<float> r;
  std::string err;
  if (!as_run(m, x.data(), (int)n, r, err)) { throwJ(env, err); return nullptr; }
  jfloatArray ja = env->NewFloatArray((jsize)r.size());
  if (!ja) { throwJ(env, "out of memory"); return nullptr; }
  env->SetFloatArrayRegion(ja, 0, (jsize)r.size(), r.data());
  return ja;
}

JNIEXPORT void JNICALL Java_expo_modules_onnxfa_GpuFa_nFree(JNIEnv*, jclass, jlong h) {
  as_free((Model*)(intptr_t)h);
}

}
#endif
