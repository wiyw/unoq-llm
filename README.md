# unoq-llm (meta-unoq-llm)

A Yocto layer for the **Arduino UNO Q** (Qualcomm QRB2210 / QCM2290 SoC) that builds a
minimal, read-only, sysvinit image tuned end-to-end for **llama.cpp** inference on the
Adreno 702 GPU and the four Cortex-A53 cores.

This is the `uno-q` machine from
[meta-qcom-arduino](https://github.com/qualcomm-linux/meta-qcom-arduino) plus a layer of
performance and low-footprint customizations described below.

## Status

- **Build:** green. `core-image-minimal` builds for `uno-q` (all 5808 tasks), the layer
  parses cleanly with `bitbake-layers show-recipes`, and `yocto-check-layer` passes.
- **Hardware bring-up:** blocked on the board-specific boot handoff. Our kernel boots
  in QEMU both bare and under real UEFI firmware, and its config is nearly identical
  to the working Debian kernel, but the Yocto image never reaches userspace on the
  UNO Q. ABL/U-Boot end up in fastboot with slot A marked unbootable. There is no
  serial console (`ttyMSM0`), so each test only shows USB re-enumeration, which is
  ambiguous.
- **Reference:** Arduino's official Debian image boots on the same board and is used
  as the known-good comparison (systemd-boot + BLS type #1 entry, same U-Boot commit,
  empty `misc` environment).
- **Board state:** official Debian restored via EDL; a kexec/ESP experiment may leave
  a test kernel on the ESP until the official ESP is written back.
- **Next:** serial console on `ttyMSM0`, or a stock-BSP build as a baseline, or deploy
  the tuned llama.cpp stack onto the working Debian image and measure there. The
  full investigation log is in [docs/BRINGUP.md](docs/BRINGUP.md); the `tune-llama.sh`
  sweep runs once the board boots our image.

## Hardware

| Part | Details |
|---|---|
| SoC | Qualcomm Dragonwing QRB2210 (QCM2290), 4x ARM Cortex-A53 @ 2.0 GHz |
| GPU | Adreno 702 (a6xx), OpenCL via the vendor `qcom-adreno` userspace |
| RAM | 4 GB LPDDR4X (the layer also builds for 2 GB boards) |
| MCU | STM32U585 (not targeted by this layer; runs Zephyr) |
| Storage | eMMC, A/B slots managed by ABL + `qbootctl` |

## What the image is

`core-image-minimal` with this layer's configuration (`conf/kas/unoq-llm.yml`):

- **Init:** `sysvinit` + busybox `mdev` (no systemd, no udev), glibc (mandatory for the
  proprietary Adreno userspace).
- **Read-only rootfs:** `read-only-rootfs`, with tmpfs on `/tmp`, `/run`, `/var/log`,
  `/var/volatile` and `/var/cache/opencl`; `/dev/shm` is a huge-page tmpfs so the model and
  KV cache live on 2 MB pages.
- **USB-C networking:** the port is a configfs USB gadget (`usb0`, ECM by default so macOS
  works natively, RNDIS optional for Windows) at `192.168.7.2/24` with busybox `udhcpd`
  handing the host `192.168.7.10`.
- **SSH:** `dropbear`, root login with an empty password (`debug-tweaks`) for bench use.
- **adbd disabled:** `android-tools-adbd` is excluded and any foreign gadget is unbound
  from the UDC, so `usb0` owns the port exclusively.
- **GPU/OpenCL:** `qcom-adreno-cl` (provides `virtual-opencl-icd`) + `kgsl-dlkm` +
  `opencl-icd-loader`, with only the Adreno firmware packages installed.
- **No desktop bloat:** no Wayland/X11, no Mesa desktop stack, no Bluetooth, no audio, no
  container runtimes, no WiFi stack, `IMAGE_LINGUAS=""`, `NO_RECOMMENDATIONS=1`.

## Performance tuning

### Kernel (`speed.cfg`)

- USB gadget built in: `USB_GADGET`, `USB_CONFIGFS`, `USB_CONFIGFS_ECM/RNDIS`,
  `USB_ETH`, DWC3 (Qualcomm glue).
- Latency: `HZ_1000`, `PREEMPT`, high-res timers, `NO_HZ_FULL` (tickless isolated cores).
- Memory: transparent huge pages always, tmpfs, zram swap with LZ4, LZ4-compressed kernel.
- Overhead removed: `KSM=n`, `AUDIT=n`, `SLUB_DEBUG=n`, `FTRACE=n`.
- `devfreq`/`cpufreq` performance governors built in.

### Kernel command line

```
quiet loglevel=0 mitigations=off isolcpus=1,2,3 rcu_nocbs=1,2,3 irqaffinity=0
nohz_full=1-3 usbcore.autosuspend=-1 cpuidle.off=1 init_on_alloc=0 init_on_free=0
random.trust_cpu=on sched_autogroup_enabled=0 workqueue.power_efficient=0
init=/sbin/preinit ro
```

Cores 1-3 are isolated for inference; core 0 takes all IRQs and housekeeping.

### Boot and runtime (`/sbin/preinit`, `/etc/init.d/llm-setup`)

- `/sbin/preinit` (busybox sh, runs as PID 1 before sysvinit) mounts the volatile
  filesystems, brings up `usb0` + DHCP and dropbear first, then applies the tuning and
  `exec /sbin/init`.
- CPU/GPU/bus governors locked to `performance`; KGSL `force_clk_on`, `force_bus_on`,
  `force_rail_on`, `idle_timer=10000`, `min_pwrlevel=0`.
- IRQs and unbound workqueues pinned to core 0.
- eMMC: `none` scheduler, 2 MB read-ahead. Model copied to `/dev/shm` (huge pages) and the
  source page cache dropped.
- VM/network: `swappiness=1`, `dirty_ratio=10`, `page-cluster=0`, `overcommit=1`,
  RT throttling off, 4 MB TCP buffers, 512 MB LZ4 zram swap.
- `llama-server` runs as SCHED_RR 50 pinned to cores 1-3:
  `-ngl 99 -t 3 -tb 3 -c 4096 -b 512 -ub 512 -np 1 --no-webui --no-warmup -fa on
  --load-mode mmap+mlock -cram 256 --cache-type-k q8_0 --cache-type-v q8_0
  --cache-reuse 256` (draft model auto-detected).

### llama.cpp build (`llama-cpp_git.bb`)

Adreno OpenCL kernels, embedded kernels, no OpenMP (pthreads), no Hexagon, LTO,
`GGML_CPU_AARCH64`, `GGML_CPU_ARM_ARCH=armv8-a+crc+crypto`, `GGML_SCHED_NO_REALLOC`,
`GGML_LLAMAFILE`, and per-recipe flags:
`-O3 -mcpu=cortex-a53+crc+crypto -mtune=cortex-a53 -ffast-math -flto -fno-plt
-fomit-frame-pointer -funroll-loops`.
Cortex-A53 is ARMv8.0-A: no `dotprod`, `i8mm` or `fp16` instructions are emitted.

Adreno 702 is a6xx, which does not expose `cl_khr_subgroups`; llama.cpp detects that at
runtime and `GGML_OPENCL_USE_ADRENO_KERNELS=ON` selects the Adreno-safe kernels. Q4_0 is
the weight format Qualcomm's OpenCL kernels are tuned for.

## Layer contents

```
conf/layer.conf                              layer registration
conf/kas/unoq-llm.yml                         kas fragment: local.conf settings + layer
conf/kas/unoq-llm-adbd.yml                    opt-in adbd debug fragment
recipes-ai/llama-cpp/llama-cpp_git.bb         llama.cpp with Adreno OpenCL
recipes-core/busybox/busybox_%.bbappend       enables the mdev applet
recipes-core/busybox/busybox/mdev.cfg         busybox config fragment
recipes-core/llm-setup/llm-setup_1.0.bb       installs init script, preinit, benchmark
recipes-core/llm-setup/files/preinit          early PID-1 setup, hands off to sysvinit
recipes-core/llm-setup/files/llm-setup        hardware tuning + llama-server launcher
recipes-core/llm-setup/files/llm-setup.default  /etc/default/llm-setup knobs
recipes-core/llm-setup/files/tune-llama.sh    on-device llama-bench sweep
recipes-kernel/linux/linux-qcom-next_git.bbappend  adds the kernel fragment
recipes-kernel/linux/linux-qcom-next/speed.cfg     kernel config fragment
```

## Build

Layers needed: `meta` (oe-core), `meta-qcom`, `meta-qcom-arduino`,
`meta-openembedded/meta-oe` (OpenCL headers/loader), and this layer.

The kas fragment assumes the layer is at `/home/greyson/yocto/meta-unoq-llm`; adjust the
`BBLAYERS` path for your workspace. Build inside a Linux filesystem (ext4/btrfs), never on
a macOS share.

```sh
git clone https://github.com/qualcomm-linux/meta-qcom-arduino
git clone https://github.com/qualcomm-linux/meta-qcom
git clone https://github.com/openembedded/openembedded-core oe-core
git clone https://github.com/openembedded/bitbake
git clone https://github.com/openembedded/meta-openembedded
git clone <this repo> meta-unoq-llm
kas build meta-qcom-arduino/ci/uno-q.yml:meta-unoq-llm/conf/kas/unoq-llm.yml
```

Output: `build/tmp/deploy/images/uno-q/` (the `*.qcomflash` bundle is what you flash).

## Flash

No SD slot: use Qualcomm Emergency Download (EDL). Put the board in EDL (JCTL jumper
installed, power-cycle, USB-C connected), build [qdl](https://github.com/linux-msm/qdl),
then:

```sh
qdl --storage emmc prog_firehose_ddr.elf rawprogram*.xml patch*.xml
```

Remove the jumper and power-cycle afterwards. Keep the factory image: EDL lives in mask
ROM, so the board is recoverable.

## Runtime

- Put a Q4_0 GGUF at `/usr/share/models/model-q4_0.gguf` (optional draft model at
  `draft-q4_0.gguf`), or edit `/etc/default/llm-setup`.
- SSH over USB-C: `ssh root@192.168.7.2` (empty password). The Mac gets its address from
  the device's DHCP server; use `USB_DHCP="0"` and a static `192.168.7.1` on the Mac if you
  prefer.
- `llama-server` listens on `:8080`.
- For an adb debug build, copy `conf/kas/unoq-llm-adbd.yml` into the BSP checkout
  and append it to the kas command (kas only composes files from the same repo);
  it bundles `android-tools-adbd` and `llm-setup` starts it (`ADBD=1`).
- Run `/usr/bin/tune-llama.sh` to sweep threads, batch/ubatch, KV type, flash attention
  and GPU offload with `llama-bench` (it stops the server first and restores it after,
  logs frequencies and thermal zones, and writes `/tmp/llama-bench.txt`).

## Maintainer / contributing

Maintainer: wiyw <207949873+wiyw@users.noreply.github.com>

Patches are welcome as pull requests, or with `git send-email` to the address
above (`git format-patch` output, Yocto-style signed-off-by). When changing
recipes, validate with:

```sh
kas dump meta-qcom-arduino/ci/uno-q.yml:meta-unoq-llm/conf/kas/unoq-llm.yml
bitbake-layers show-recipes llama-cpp
```

## Caveats

- `debug-tweaks` means root SSH with an empty password: bench/lab use only.
- SSH host keys are regenerated on every boot (read-only rootfs, keys live in
  tmpfs), so the Mac will see a new key each time. Add to `~/.ssh/config`:
  ```
  Host 192.168.7.2
      StrictHostKeyChecking accept-new
      UserKnownHostsFile /dev/null
  ```
- q8_0 KV + flash attention can hit the Adreno `SET_ROWS` bug on some drivers; set
  `KV_TYPE="f16"` in `/etc/default/llm-setup` if a run crashes.
- `--flash-attn` syntax drifts across llama.cpp versions; this layer uses
  `-fa on` for current master (`SRCREV=AUTOREV`). Pin a revision for reproducible builds.
- KGSL is an out-of-tree vendor module (`kgsl-dlkm`), so it cannot be built into the
  kernel; it is modprobed at the earliest userspace point instead.
- mdev does not apply udev rules (`kgsl.rules`); the stack runs as root so this is moot,
  and `qbootctl` calls are best-effort.
- Model files are not included.

## Sources

- [qualcomm-linux/meta-qcom-arduino](https://github.com/qualcomm-linux/meta-qcom-arduino)
- [qualcomm-linux/meta-qcom](https://github.com/qualcomm-linux/meta-qcom)
- [ggml-org/llama.cpp](https://github.com/ggml-org/llama.cpp) (OpenCL backend docs and PRs)
- Armbian's `arduino-uno-q` board configs (cross-check of board facts only)
