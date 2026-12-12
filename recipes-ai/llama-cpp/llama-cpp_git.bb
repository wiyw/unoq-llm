SUMMARY = "llama.cpp LLM inference with Adreno OpenCL and AArch64 CPU backends"
HOMEPAGE = "https://github.com/ggml-org/llama.cpp"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://LICENSE;md5=223b26b3c1143120c87e2b13111d3e99"

SRC_URI = "git://github.com/ggml-org/llama.cpp.git;branch=master;protocol=https"
SRCREV = "442cadfdc8172caac4c84efef515c4bccd912d40"


COMPATIBLE_MACHINE = "uno-q"

DEPENDS = "opencl-headers opencl-icd-loader"

inherit cmake

OECMAKE_TARGET_COMPILE = "llama-cli llama-server llama-bench"

EXTRA_OECMAKE = " \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF \
    -DGGML_CPU_AARCH64=ON \
    -DGGML_CPU_ARM_ARCH=armv8-a+crc+crypto \
    -DGGML_LTO=ON \
    -DGGML_SCHED_NO_REALLOC=ON \
    -DGGML_LLAMAFILE=ON \
    -DGGML_OPENCL_PROFILING=OFF \
    -DGGML_OPENMP=OFF \
    -DGGML_BACKEND_DL=OFF \
    -DGGML_OPENCL=ON \
    -DGGML_OPENCL_EMBED_KERNELS=ON \
    -DGGML_OPENCL_USE_ADRENO_KERNELS=ON \
    -DGGML_OPENCL_USE_ADRENO_BIN_KERNELS=OFF \
    -DGGML_HEXAGON=OFF \
    -DLLAMA_BUILD_TESTS=OFF \
    -DLLAMA_BUILD_EXAMPLES=OFF \
    -DLLAMA_BUILD_SERVER=ON \
    -DLLAMA_CURL=OFF \
    -DLLAMA_OPENSSL=OFF \
"

CFLAGS:append = " -O3 -mcpu=cortex-a53+crc+crypto -mtune=cortex-a53 -ffast-math -fno-finite-math-only -flto -fno-plt -fomit-frame-pointer -funroll-loops"
CXXFLAGS:append = " -O3 -mcpu=cortex-a53+crc+crypto -mtune=cortex-a53 -ffast-math -fno-finite-math-only -flto -fno-plt -fomit-frame-pointer -funroll-loops"

RDEPENDS:${PN} += "qcom-adreno-cl kgsl-dlkm opencl-icd-loader"

do_install() {
    install -d ${D}${bindir}
    for b in llama-cli llama-server llama-bench; do
        bin=$(find ${B} -type f -name "$b" | head -n 1)
        if [ -z "$bin" ]; then
            bbfatal "$b was not produced by the build"
        fi
        install -m 0755 "$bin" ${D}${bindir}/
    done
}

PACKAGE_DEBUG_SPLIT_STYLE = "debug-without-src"
