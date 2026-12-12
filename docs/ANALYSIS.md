# Analysis: why the Yocto image does not boot on the UNO Q

State as of the last hardware session. The short version: the image builds and
the kernel is demonstrably valid, but something in the board-specific boot path
stops before userspace, and without a serial console every experiment is
ambiguous.

## Established facts

1. `core-image-minimal` builds for `uno-q` and the layer passes parse and
   `yocto-check-layer` checks.
2. The flashed Yocto image never reached userspace. ABL/U-Boot ended up in
   fastboot with slot A marked `unbootable` after failed attempts.
3. Arduino's official Debian image boots on the same board:
   U-Boot -> systemd-boot -> BLS type #1 entry (plain PE kernel + zstd initrd)
   -> Debian systemd.
4. Our UKI-based ESP does not boot on the board.
5. Swapping our kernel (+ our initramfs, or Debian's initramfs) into the
   official ESP still does not reach `usb0`.
6. Our kernel Image boots in QEMU, both bare (`-M virt -kernel`) and under real
   UEFI firmware (edk2) with our UKI as the EFI application.
7. Kernel config compared with the booting Debian kernel: nearly identical on
   every relevant option (differences only in `AUDIT`, `KSM`, `SLUB_DEBUG`,
   `CRYPTO_LZ4`, `USB_CONFIGFS`).
8. Under kexec from the running Debian system, our kernel and a stock-BSP
   kernel (built without our config fragment) fail the same way. kexec is
   therefore not a usable oracle on this board.

## Ruled out (with the evidence)

| Hypothesis | Why it is unlikely |
|---|---|
| Invalid kernel binary | Boots in QEMU bare and under UEFI |
| Broken EFI stub / UKI packaging per se | UKI runs as an EFI app under edk2 in QEMU |
| eMMC driver missing in initramfs | `MMC`, `MMC_BLOCK`, `MMC_SDHCI_MSM` are built-in |
| USB controller in host mode | `dr_mode` unset in the board DT (dual-role default) |
| Wrong kernel cmdline in the image | Extracted from the UKI: expected string |
| Initramfs ignoring `init=` | Source: `switch_root ... ${bootparam_init:-/sbin/init}` |
| Empty U-Boot environment | The official image also ships an empty `misc` |
| `qbootctl` / slot marking | Runs after userspace; symptom, not cause |
| Our config fragment killing boot | No positive evidence; stock kernel fails identically in the only test available |

## Remaining hypotheses

1. **Early hardware-specific crash of the downstream kernel.** The BSP kernel
   targets the `uno-q` machine as defined in `meta-qcom-arduino`, which may
   not match the retail board revision/firmware (retail boots Arduino's
   Debian). A memory-map, PSCI/SMC or DDR-related early fault would look
   exactly like what we see (death within ~2 s, no console).
2. **UEFI handoff of the UKI.** The board path is U-Boot -> systemd-boot ->
   UKI; Debian's path is U-Boot -> systemd-boot -> kernel+initrd. The UKI layer
   (systemd-stub) has never been proven on this board.
3. **Our initramfs/rootfs.** A mount or `switch_root` failure would hang
   silently, and `preinit` suppresses mount errors. This would not prevent an
   early USB gadget in principle, but it can look like a dead board.
4. **Boot firmware mismatch.** The original flash wrote the BSP's XBL/ABL/GPT,
   which differ from the retail layout (partition offsets and sizes). Later
   tests used the official firmware, so this only applies to the first
   flash.

## Why it cannot be resolved without a console

The only observable channel is USB re-enumeration. A crashed kernel, a hung
initramfs and a failed userspace all produce the same observation (nothing, or
a reset). kexec is confounded (the stock kernel fails too), and QEMU cannot
model the QRB2210 firmware interaction. A serial capture of `ttyMSM0` would
show the last kernel message immediately.

## Next step being taken

A full stock-BSP image build (`kas build meta-qcom-arduino/ci/uno-q.yml`,
`core-image-base`, no custom layer) is the last blind bisect: if the stock BSP
image boots on the board, the problem is in this layer's configuration and the
search space narrows; if it does not, the BSP target itself does not match the
retail hardware and the bring-up moves to firmware/board-revision territory.
