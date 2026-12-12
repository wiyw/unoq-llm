# Security policy

This layer produces a development/bench image for the Arduino UNO Q, not a
hardened product. Report issues privately through GitHub Security Advisories
on this repository; open a normal issue for anything non-sensitive.

## Intentional design choices that are not secure

- `empty-root-password` + `allow-root-login` is enabled: root can log in over SSH with an empty password.
- The rootfs is read-only, but SSH host keys are regenerated in tmpfs on every
  boot, and the USB link serves DHCP to whatever host is plugged in.
- There is no firewall, no user management and no update mechanism.

Do not expose the board (or its USB host link) to untrusted networks. If you
need a deployable image, remove `empty-root-password` + `allow-root-login`, add an SSH key or password,
and drop the empty-root-password features.
