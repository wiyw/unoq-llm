SUMMARY = "UNO Q LLM early preinit, hardware tuning, USB gadget and llama-server launcher"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://llm-setup \
    file://llm-setup.default \
    file://preinit \
    file://tune-llama.sh \
"

S = "${UNPACKDIR}"

inherit update-rc.d

INITSCRIPT_NAME = "llm-setup"
INITSCRIPT_PARAMS = "start 99 2 3 4 5 . stop 10 0 1 6 ."

RDEPENDS:${PN} += "iproute2 util-linux dropbear llama-cpp busybox"

do_install() {
    install -d ${D}${sysconfdir}/init.d ${D}${sysconfdir}/default ${D}${bindir} ${D}${base_sbindir}
    install -d ${D}${datadir}/models ${D}${datadir}/opencl-cache
    install -m 0755 ${UNPACKDIR}/llm-setup ${D}${sysconfdir}/init.d/llm-setup
    install -m 0644 ${UNPACKDIR}/llm-setup.default ${D}${sysconfdir}/default/llm-setup
    install -m 0755 ${UNPACKDIR}/preinit ${D}${base_sbindir}/preinit
    install -m 0755 ${UNPACKDIR}/tune-llama.sh ${D}${bindir}/tune-llama.sh
}

FILES:${PN} += "${datadir}/models ${datadir}/opencl-cache"

do_install:append() {
    chown -R root:root ${D}
}
