#!/bin/sh
# Empirical llama-bench sweep on the live hardware: threads, batch/ubatch,
# KV cache type, flash attention and GPU offload.
#
# Runs pinned to the isolated cores (1-3), with the same OpenCL environment as
# llama-server, and stops the server first so it cannot skew the numbers.
# CPU/GPU frequencies and thermal zones are logged around every case.

MODEL=${MODEL:-/dev/shm/model.gguf}
BENCH=${BENCH:-/usr/bin/llama-bench}
OUT=${OUT:-/tmp/llama-bench.txt}
COOLDOWN=${COOLDOWN:-3}
BENCH_EXTRA=${BENCH_EXTRA:-}

[ -r "$MODEL" ] || { echo "missing $MODEL (copy a GGUF there first)"; exit 1; }
[ -x "$BENCH" ] || { echo "missing $BENCH"; exit 1; }

ulimit -l unlimited 2>/dev/null || true
export OPENCL_CACHE_DIR=${OPENCL_CACHE_DIR:-/var/cache/opencl}
export GGML_OPENCL_ADRENO_XMEM_GEMM=${GGML_OPENCL_ADRENO_XMEM_GEMM:-1}

SERVER_WAS_RUNNING=0
if [ -f /var/run/llama-server.pid ] && kill -0 "$(cat /var/run/llama-server.pid)" 2>/dev/null; then
    SERVER_WAS_RUNNING=1
    echo "stopping llama-server for the duration of the sweep"
    /etc/init.d/llm-setup stop
fi
trap "[ $SERVER_WAS_RUNNING = 1 ] && /etc/init.d/llm-setup start" EXIT INT TERM

snapshot() {
    echo "--- $1 ---"
    for f in /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq; do
        [ -r "$f" ] && echo "cpu$(echo "$f" | sed "s|.*cpu\\([0-9]*\\)/.*|\\1|"): $(cat "$f") kHz"
    done
    for f in /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq /sys/class/kgsl/kgsl-3d0/devfreq/max_freq; do
        [ -r "$f" ] && echo "$f: $(cat "$f")"
    done
    for z in /sys/class/thermal/thermal_zone*/temp; do
        [ -r "$z" ] && echo "$(dirname "$z" | xargs basename): $(cat "$z")"
    done
}

run() {
    echo
    echo "### llama-bench $*"
    snapshot before
    taskset -c 1-3 "$BENCH" -m "$MODEL" -r 3 $BENCH_EXTRA "$@"
    snapshot after
    sleep "$COOLDOWN"
}

{
    snapshot start
    for t in 2 3 4; do
        for b in 256 512; do
            run -t "$t" -b "$b"
        done
    done
    for ub in 128 256 512; do
        run -t 3 -b 512 -ub "$ub"
    done
    for ctk in f16 q8_0 q4_0; do
        run -t 3 -b 512 -ctk "$ctk" -ctv "$ctk"
    done
    for fa in 0 1; do
        run -t 3 -b 512 -fa "$fa"
    done
    run -t 3 -b 512 -fa 1 -ctk q8_0 -ctv q8_0
    for ngl in 0 20 50 99; do
        run -t 3 -b 512 -ngl "$ngl"
    done
    run -t 3 -b 512 -ngl 99 -nkvo
    snapshot end
} 2>&1 | tee "$OUT"
