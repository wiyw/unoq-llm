# Bring-up log

Chronological notes from getting `meta-unoq-llm` onto an actual Arduino UNO Q.
Kept because most of the knowledge here is the *dead ends*.

## Build

- `core-image-minimal` for `uno-q` builds (5808 tasks). Layer parses with
  `bitbake-layers show-recipes`, `yocto-check-layer` passes.
- `qcomflash` bundle produced in `build/tmp/deploy/images/uno-q/`
  (`prog_firehose_ddr.elf`, `rawprogram0.xml`, `patch0.xml`, rootfs/efi images).

## Flashing (EDL)

- UNO Q has no SD slot; flashing is Qualcomm EDL (JCTL jumper + USB-C), with
  `qdl --storage emmc prog_firehose_ddr.elf rawprogram0.xml patch0.xml`.
- The board is always recoverable: EDL lives in mask ROM.
- Flashing the Yocto bundle reported success ("partition 0 is now bootable"),
  but the board never reached userspace. ABL/U-Boot eventually exposed a
  fastboot gadget with `slot-unbootable:a:yes`, `slot-successful:a:no`.
- Also experimented with `arduino-flasher-cli` (wraps qdl): workable in
  principle, but it expects Arduino's Debian image layout (GPT/userdata logic).

## Reference: the official Debian image

- Downloaded `arduino-unoq-debian-image-20260528-558.tar.zst` from
  `downloads.arduino.cc` (index: `debian-im/Stable/info.json`), sha256 verified.
- It is a qcomflash-style bundle plus `disk-sdcard.img.{esp,root,home}`.
- Boot chain: U-Boot (`boot.img`, same U-Boot commit as ours) ->
  systemd-boot (`EFI/BOOT/BOOTAA64.EFI`) -> a BLS type #1 entry
  (`loader/entries/*.conf`) pointing at a plain PE `linux` Image and a
  zstd initrd. `misc` (U-Boot env) is empty in this image.
- Restored it with qdl; board boots fine.

## Debugging without a serial console

The UNO Q debug console is `ttyMSM0`; without a USB-TTL adapter everything
is observed through USB re-enumeration, which is ambiguous.

- `adb` works on the official image (`arduino` user). Password was expired;
  resetting it via `passwd` enabled `sudo`.
- kexec loop: built kexec-tools in the VM (`--without-xen`) and kexec'ed our
  Image + initramfs from the running Debian system (safe: flash untouched).
  `kexec_file_load` rejects initrds on this kernel; `kexec_load` works.
  Results were ambiguous - a failed kernel and a failed initramfs both end in
  a reboot or hang with no visible log.
- QEMU: our Image boots fine bare (`-M virt -kernel`) and under real UEFI
  (edk2 `QEMU_EFI.fd` with the UKI as the EFI app), so kernel, EFI stub and
  config are structurally sound.
- QEMU with the UNO Q DTB dies at the first PSCI `smc` - a QEMU artifact
  (no EL3), not representative of hardware.
- Kernel config comparison with Debian's kernel: near identical. Differences:
  `AUDIT`, `KSM`, `SLUB_DEBUG`, `CRYPTO_LZ4=m`, `USB_CONFIGFS=m` (Debian) vs
  ours (inverted for the first three, `=y` for the latter).

## Findings that were fixed in the layer along the way

- `debug-tweaks` is no longer a valid IMAGE_FEATURE in current oe-core; use
  `allow-empty-password empty-root-password allow-root-login`.
- `S = "${WORKDIR}"` / `S = "${WORKDIR}/git"` are rejected; use `UNPACKDIR`
  or no `S` at all for git recipes.
- busybox-mdev was selected but the mdev applet is not in oe-core's default
  config; added `busybox_%.bbappend` + `mdev.cfg`.
- `opencl-icd-loader` RRECOMMENDS `virtual-opencl-icd`, which resolves to mesa
  as well as the Adreno ICD; dropped it (mesa was pulled into the graph).
- `-ffast-math` implies `-ffinite-math-only`, which llama.cpp rejects at
  compile time; append `-fno-finite-math-only`.
- llama.cpp master moved `--mlock/--no-mmap` to `--load-mode`, and
  `--flash-attn` takes a value now.
- llama-server defaults to an 8 GiB prompt cache (`cache_ram_mib`); capped at
  256 MiB.
- OpenSSL leaked into llama-server from the sysroot; `LLAMA_OPENSSL=OFF`.
- KGSL is an out-of-tree vendor module and cannot be built-in; loaded early
  from userspace instead, and its own modprobe.d entry blacklists it, so
  `modprobe -i` is required.
- Package QA: source package carried TMPDIR paths
  (`PACKAGE_DEBUG_SPLIT_STYLE = "debug-without-src"`), empty dirs unshipped,
  host ownership from a pseudo lock race after killing a build.

## kexec results (not trustworthy as an oracle)

- Tested via `kexec_load` from the running Debian system: our kernel Image,
  the same Image with a debug initramfs, and a stock-BSP kernel built without
  our config fragment (`SRC_URI:remove` of `speed.cfg`).
- All of them behave the same way: the board reboots and comes back on
  Debian's kernel. Even the stock, CI-tested BSP kernel does this.
- Conclusion: kexec on this board cannot distinguish "kernel is fine" from
  "kernel crashed", so the config-fragment hypothesis is unresolved but no
  longer supported by this evidence. Our kernel does boot in QEMU, bare and
  under UEFI, with both configs.

## Current state

Unresolved: why the Yocto image does not boot on the board while the official
Debian image does. The kernel is not obviously at fault, and every no-serial
experiment (kexec, ESP kernel swaps, QEMU) has been inconclusive or
confounded. The reliable next step is a serial console on `ttyMSM0` - any
USB-TTL source works, including another Arduino/MCU board wired as a bridge.
Alternatives: deploy the tuned llama.cpp stack onto the working Debian image
and measure there, or a full stock-BSP image build as a last blind bisect.
