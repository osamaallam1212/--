# 5.4.0: مشغّل موديلات المحاذاة على الـ GPU (ncnn + Vulkan) — arm64-v8a بس.
# باقي المعماريات بتتبني نسخة فاضية (مافيهاش GPU) ⇒ التطبيق يرجع للـ CPU ويطلّع إشعار.
cmake_minimum_required(VERSION 3.10)
project(asgpu)
set(CMAKE_CXX_STANDARD 17)
add_library(asgpu SHARED src/main/cpp/asgpu.cpp)
set(NCNN_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/ncnn/${ANDROID_ABI})
if(EXISTS ${NCNN_ROOT}/lib/cmake/ncnn/ncnnConfig.cmake)
  set(ncnn_DIR ${NCNN_ROOT}/lib/cmake/ncnn)
  find_package(ncnn REQUIRED)
  target_compile_definitions(asgpu PRIVATE AS_NCNN=1)
  target_link_libraries(asgpu ncnn)
else()
  target_compile_definitions(asgpu PRIVATE AS_NCNN=0)
endif()
target_link_libraries(asgpu android log)
# حجم أصغر: إخفاء الرموز اللي مش محتاجينها + إزالة الأجزاء غير المستخدمة
target_compile_options(asgpu PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections -O2)
target_link_options(asgpu PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
